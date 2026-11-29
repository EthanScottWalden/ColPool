// Race tests for the seat path (#40, RISK-03). Each case runs 20 times with fresh ids and checks
// the outcome counts and the seat invariants after every run.
import { describe, it } from "node:test";
import assert from "node:assert/strict";
import { applySeatPlan, loadSeatContext, planLeave, planRemove, SeatRefusal } from "../../src/shared/seats/index.ts";
import { requestId } from "../../src/shared/schema/request.ts";
import {
  assertSeatInvariants, db, decideWith, NOW, postedSeries, req, seedAccepted, send, snap, student, type Auth,
} from "../helpers/seats.ts";

const RUNS = 20;
const rid = requestId;
const handler = decideWith();
const accept = (host: Auth, seriesId: string, rider: NonNullable<Auth>, weekday = "mon") =>
  handler(req(host, { requestId: rid(seriesId, rider.uid), weekday, decision: "accept" }));

/** Runs the calls together and returns the settled results. */
const race = (...calls: Promise<unknown>[]) => Promise.allSettled(calls);
const ok = (rs: PromiseSettledResult<unknown>[]) => rs.filter((r) => r.status === "fulfilled").length;
const codes = (rs: PromiseSettledResult<unknown>[]) =>
  rs.filter((r): r is PromiseRejectedResult => r.status === "rejected").map((r) => `${r.reason.code}:${r.reason.details?.reason ?? ""}`);

describe("decideRequestDay races", () => {
  it("two accepts for the last seat: exactly one succeeds", async () => {
    for (let i = 0; i < RUNS; i++) {
      const host = await student();
      const [a, b] = [await student(), await student()];
      const id = await postedSeries(host.uid, { maxRiders: 2, weekdays: ["mon", "wed"] });
      await seedAccepted(id, host.uid, `ph-${id}`, "mon");
      await db.doc(`series/${id}`).update({ "openSeats.mon": 1 });
      for (const r of [a, b]) await send(req(r, { seriesId: id, weekdays: ["mon", "wed"] }));
      const rs = await race(accept(host, id, a), accept(host, id, b));
      assert.equal(ok(rs), 1, `run ${i}: ${JSON.stringify(codes(rs))}`);
      assert.ok(codes(rs).every((c) => c === "failed-precondition:day-not-pending" || c === "failed-precondition:full"), codes(rs).join());
      assert.equal((await snap(`series/${id}`)).openSeats.mon, 0);
      assert.deepEqual((await snap(`series/${id}`)).openWeekdays, ["wed"]);
      await assertSeatInvariants(id);
    }
  });

  it("the roster cap holds: six riders max with concurrent accepts", async () => {
    for (let i = 0; i < RUNS; i++) {
      const host = await student();
      const [a, b, c] = [await student(), await student(), await student()];
      const id = await postedSeries(host.uid, { maxRiders: 6, weekdays: ["mon"] });
      for (let k = 0; k < 4; k++) await seedAccepted(id, host.uid, `ph${k}-${id}`, "mon");
      await db.doc(`series/${id}`).update({ "openSeats.mon": 2 });
      for (const r of [a, b, c]) await send(req(r, { seriesId: id, weekdays: ["mon"] }));
      // Two seats, three concurrent accepts: exactly two succeed, the third finds the day full.
      const rs = await race(accept(host, id, a), accept(host, id, b), accept(host, id, c));
      assert.equal(ok(rs), 2, `run ${i}: ${JSON.stringify(codes(rs))}`);
      assert.equal((await snap(`series/${id}/rosters/mon`)).riderIds.length, 6);
      await assertSeatInvariants(id);
    }
  });

  it("roster cap, last seat: five on the roster and two accepts, exactly one succeeds", async () => {
    for (let i = 0; i < RUNS; i++) {
      const host = await student();
      const [a, b] = [await student(), await student()];
      const id = await postedSeries(host.uid, { maxRiders: 6, weekdays: ["mon"] });
      for (let k = 0; k < 5; k++) await seedAccepted(id, host.uid, `ph${k}-${id}`, "mon");
      await db.doc(`series/${id}`).update({ "openSeats.mon": 1 });
      for (const r of [a, b]) await send(req(r, { seriesId: id, weekdays: ["mon"] }));
      const rs = await race(accept(host, id, a), accept(host, id, b));
      assert.equal(ok(rs), 1, `run ${i}: ${JSON.stringify(codes(rs))}`);
      assert.equal((await snap(`series/${id}/rosters/mon`)).riderIds.length, 6);
      await assertSeatInvariants(id);
    }
  });

  it("accept racing a release stays consistent", async () => {
    for (let i = 0; i < RUNS; i++) {
      const host = await student();
      const [leaver, joiner] = [await student(), await student()];
      const id = await postedSeries(host.uid, { maxRiders: 1, weekdays: ["mon"] });
      // The joiner asks while a seat is open, then the leaver takes it.
      await send(req(joiner, { seriesId: id, weekdays: ["mon"] }));
      await seedAccepted(id, host.uid, leaver.uid, "mon");
      await db.doc(`series/${id}`).update({ "openSeats.mon": 0, openWeekdays: [] });
      // The real leave planner, run in a transaction.
      const release = db.runTransaction(async (tx) => {
        const ctx = await loadSeatContext(tx, db, { kind: "exit", weekdays: ["mon"], requestId: rid(id, leaver.uid), weekday: "mon", now: NOW });
        applySeatPlan(tx, db, planLeave(ctx));
      });
      const rs = await race(accept(host, id, joiner), release);
      // The release always succeeds. The accept succeeds only when it runs after the release.
      assert.equal(rs[1]!.status, "fulfilled", `run ${i}`);
      assert.ok(rs[0]!.status === "fulfilled" || codes(rs)[0] === "failed-precondition:full", `run ${i}: ${JSON.stringify(codes(rs))}`);
      const s = await snap(`series/${id}`);
      assert.equal(s.openSeats.mon, rs[0]!.status === "fulfilled" ? 0 : 1);
      await assertSeatInvariants(id);
    }
  });

  it("remove is refused when the day is not accepted", async () => {
    const host = await student();
    const rider = await student();
    const id = await postedSeries(host.uid);
    await send(req(rider, { seriesId: id, weekdays: ["mon"] }));
    await assert.rejects(
      db.runTransaction(async (tx) => {
        const ctx = await loadSeatContext(tx, db, { kind: "exit", weekdays: ["mon"], requestId: rid(id, rider.uid), weekday: "mon", now: NOW });
        applySeatPlan(tx, db, planRemove(ctx));
      }),
      SeatRefusal,
    );
  });

  it("two hosts accepting the same rider on conflicting weekdays: exactly one succeeds", async () => {
    for (let i = 0; i < RUNS; i++) {
      const [hostA, hostB, rider] = [await student(), await student(), await student()];
      const a = await postedSeries(hostA.uid, { weekdays: ["mon"] });
      const b = await postedSeries(hostB.uid, { weekdays: ["mon"] });
      await send(req(rider, { seriesId: a, weekdays: ["mon"] }));
      await send(req(rider, { seriesId: b, weekdays: ["mon"] }));
      const rs = await race(accept(hostA, a, rider), accept(hostB, b, rider));
      assert.equal(ok(rs), 1, `run ${i}: ${JSON.stringify(codes(rs))}`);
      assert.ok(codes(rs).every((c) => c === "failed-precondition:day-not-pending" || c === "failed-precondition:conflict"), codes(rs).join());
      const winner = rs[0]!.status === "fulfilled" ? a : b;
      const loser = winner === a ? b : a;
      assert.equal((await snap(`requests/${rid(winner, rider.uid)}`)).days.mon.status, "accepted");
      assert.equal((await snap(`requests/${rid(loser, rider.uid)}`)).days.mon.status, "declined");
      await assertSeatInvariants(a);
      await assertSeatInvariants(b);
    }
  });

  it("with a barrier between the reads, two accepts for the last seat still give one success", async () => {
    // Both transactions finish their reads before either writes (2 s cap so a lock wait can't hang the test).
    for (let i = 0; i < 5; i++) {
      let arrived = 0;
      let release!: () => void;
      const gate = new Promise<void>((r) => (release = r));
      const barrier = async () => {
        if (++arrived > 2) return;
        if (arrived === 2) release();
        await Promise.race([gate, new Promise((r) => setTimeout(r, 2000))]);
      };
      const h = decideWith({ afterReads: barrier });
      const host = await student();
      const [a, b] = [await student(), await student()];
      const id = await postedSeries(host.uid, { maxRiders: 1, weekdays: ["mon"] });
      for (const r of [a, b]) await send(req(r, { seriesId: id, weekdays: ["mon"] }));
      const call = (r: NonNullable<Auth>) => h(req(host, { requestId: rid(id, r.uid), weekday: "mon", decision: "accept" }));
      const rs = await race(call(a), call(b));
      assert.equal(ok(rs), 1, `run ${i}: ${JSON.stringify(codes(rs))}`);
      await assertSeatInvariants(id);
    }
  });
});
