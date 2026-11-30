// Race tests for remove, leave and withdraw (#41, #42, RISK-03). 20 runs each, invariants after every run.
import { describe, it } from "node:test";
import assert from "node:assert/strict";
import { coReason } from "../../src/shared/schema/keys.ts";
import { requestId } from "../../src/shared/schema/request.ts";
import {
  assertSeatInvariants, db, decide, leave, postedSeries, remove, req, seedAccepted, send, snap, student,
} from "../helpers/seats.ts";

const RUNS = 20;
const rid = requestId;
const ok = (rs: PromiseSettledResult<unknown>[]) => rs.filter((r) => r.status === "fulfilled").length;
const codes = (rs: PromiseSettledResult<unknown>[]) =>
  rs.filter((r): r is PromiseRejectedResult => r.status === "rejected").map((r) => `${r.reason.code}:${r.reason.details?.reason ?? ""}`);

describe("exit races", () => {
  it("remove vs leave on the same rider and day: exactly one succeeds and the seat reopens once", async () => {
    for (let i = 0; i < RUNS; i++) {
      const host = await student();
      const a = await student();
      const id = await postedSeries(host.uid, { maxRiders: 2, weekdays: ["mon"] });
      await seedAccepted(id, host.uid, a.uid, "mon");
      await db.doc(`series/${id}`).update({ "openSeats.mon": 1 });
      const rs = await Promise.allSettled([
        remove(req(host, { requestId: rid(id, a.uid), weekday: "mon" })),
        leave(req(a, { seriesId: id, target: { weekday: "mon", action: "leave" } })),
      ]);
      assert.equal(ok(rs), 1, `run ${i}: ${JSON.stringify(codes(rs))}`);
      assert.deepEqual(codes(rs), ["failed-precondition:day-not-accepted"]);
      assert.equal((await snap(`series/${id}`)).openSeats.mon, 2);
      assert.ok(["removed", "left"].includes((await snap(`requests/${rid(id, a.uid)}`)).days.mon.status));
      await assertSeatInvariants(id);
    }
  });

  it("withdraw vs accept: exactly one wins and the books match", async () => {
    for (let i = 0; i < RUNS; i++) {
      const host = await student();
      const a = await student();
      const id = await postedSeries(host.uid, { maxRiders: 2, weekdays: ["mon"] });
      await send(req(a, { seriesId: id, weekdays: ["mon"] }));
      const rs = await Promise.allSettled([
        decide(req(host, { requestId: rid(id, a.uid), weekday: "mon", decision: "accept" })),
        leave(req(a, { seriesId: id, target: { weekday: "mon", action: "withdraw" } })),
      ]);
      assert.equal(ok(rs), 1, `run ${i}: ${JSON.stringify(codes(rs))}`);
      const status = (await snap(`requests/${rid(id, a.uid)}`)).days.mon.status;
      assert.ok(status === "accepted" || status === "withdrawn");
      assert.equal((await snap(`series/${id}`)).openSeats.mon, status === "accepted" ? 1 : 2);
      await assertSeatInvariants(id);
    }
  });

  it("leave vs another rider's accept on the same weekday: no stale co: access", async () => {
    for (let i = 0; i < RUNS; i++) {
      const host = await student();
      const [a, b] = [await student(), await student()];
      const id = await postedSeries(host.uid, { maxRiders: 3, weekdays: ["mon"] });
      await seedAccepted(id, host.uid, a.uid, "mon");
      await db.doc(`series/${id}`).update({ "openSeats.mon": 2 });
      await send(req(b, { seriesId: id, weekdays: ["mon"] }));
      const rs = await Promise.allSettled([
        decide(req(host, { requestId: rid(id, b.uid), weekday: "mon", decision: "accept" })),
        leave(req(a, { seriesId: id, target: "all" })),
      ]);
      assert.equal(ok(rs), 2, `run ${i}: ${JSON.stringify(codes(rs))}`);
      const co = coReason(id, "mon");
      assert.equal((await snap(`profileAccess/${a.uid}`))?.viewers?.[b.uid]?.[co], undefined, `run ${i}: a still shows to b`);
      assert.equal((await snap(`profileAccess/${b.uid}`))?.viewers?.[a.uid]?.[co], undefined, `run ${i}: b still shows to a`);
      assert.equal((await snap(`series/${id}`)).openSeats.mon, 2);
      await assertSeatInvariants(id);
    }
  });
});
