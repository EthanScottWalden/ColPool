import { describe, it } from "node:test";
import assert from "node:assert/strict";
import { Timestamp } from "firebase-admin/firestore";
import { applySeatPlan, SeatWriteLimitError, type SeatPlan } from "../../src/shared/seats/index.ts";
import { reqReason, coReason, scheduleEntryKey } from "../../src/shared/schema/keys.ts";
import { requestId } from "../../src/shared/schema/request.ts";
import type { Weekday } from "../../src/shared/schema/weekday.ts";
import {
  assertSeatInvariants, db, decide, decideWith, notifs, postedSeries, rejects, req, seedAccepted, send, snap, student,
} from "../helpers/seats.ts";

const rid = (seriesId: string, uid: string) => requestId(seriesId, uid);
const call = (auth: any, seriesId: string, rider: any, weekday: string, decision: string) =>
  decide(req(auth, { requestId: rid(seriesId, rider.uid), weekday, decision }));

describe("decideRequestDay accept", () => {
  it("takes one seat, keeps other weekdays, stamps the day and tells only the rider", async () => {
    const host = await student("Hosty");
    const rider = await student("Ryder");
    const id = await postedSeries(host.uid);
    await send(req(rider, { seriesId: id, weekdays: ["mon", "wed"] }));

    assert.deepEqual(await call(host, id, rider, "mon", "accept"), { status: "accepted" });
    const s = await snap(`series/${id}`);
    assert.deepEqual(s.openSeats, { mon: 1, wed: 2 });
    assert.deepEqual(s.openWeekdays, ["mon", "wed"]);
    const r = await snap(`requests/${rid(id, rider.uid)}`);
    assert.equal(r.days.mon.status, "accepted");
    assert.ok(r.days.mon.acceptedAt);
    assert.deepEqual(r.days.wed, { status: "pending" });
    const sched = await snap(`schedules/${rider.uid}`);
    assert.equal(sched.entries[scheduleEntryKey(id, "mon")].state, "accepted");
    assert.equal(sched.entries[scheduleEntryKey(id, "wed")].state, "pending");
    assert.deepEqual((await snap(`series/${id}/rosters/mon`)), { hostId: host.uid, riderIds: [rider.uid] });
    assert.equal(await snap(`series/${id}/rosters/wed`), undefined);

    const mine = await notifs(rider.uid);
    assert.deepEqual(mine.map((x) => x.id), [`day_accepted_${id}_mon`]);
    assert.equal(mine[0].title, "Day accepted");
    // The host only has the request_new from the send, nothing new.
    assert.deepEqual((await notifs(host.uid)).map((x) => x.type), ["request_new"]);
    // req: access stays while a day is live.
    assert.equal((await snap(`profileAccess/${rider.uid}`)).viewers[host.uid][reqReason(id)], true);
    await assertSeatInvariants(id);
  });

  it("adds co: access both ways with riders already on the weekday", async () => {
    const host = await student();
    const [a, b, c] = [await student("A"), await student("B"), await student("C")];
    const id = await postedSeries(host.uid, { maxRiders: 3 });
    for (const r of [a, b, c]) await send(req(r, { seriesId: id, weekdays: ["mon"] }));
    await call(host, id, a, "mon", "accept");
    assert.equal((await snap(`profileAccess/${a.uid}`)).viewers?.[b.uid], undefined);
    await call(host, id, b, "mon", "accept");
    await call(host, id, c, "mon", "accept");
    const co = coReason(id, "mon");
    for (const [x, y] of [[a, b], [b, a], [a, c], [c, a], [b, c], [c, b]] as const) {
      assert.equal((await snap(`profileAccess/${x.uid}`)).viewers[y.uid][co], true, `${x.uid} sees ${y.uid}`);
    }
    // No co: with the host's own doc, and none for another weekday.
    assert.equal((await snap(`profileAccess/${a.uid}`)).viewers[host.uid][coReason(id, "wed")], undefined);
    await assertSeatInvariants(id);
  });

  it("a full weekday can't be accepted and nothing changes", async () => {
    const host = await student();
    const rider = await student();
    const id = await postedSeries(host.uid);
    await send(req(rider, { seriesId: id, weekdays: ["mon", "wed"] }));
    await db.doc(`series/${id}`).update({ "openSeats.mon": 0, openWeekdays: ["wed"] });
    await rejects(call(host, id, rider, "mon", "accept"), "failed-precondition", "full");
    assert.equal((await snap(`requests/${rid(id, rider.uid)}`)).days.mon.status, "pending");
    assert.deepEqual((await snap(`series/${id}`)).openSeats, { mon: 0, wed: 2 });
    assert.deepEqual(await notifs(rider.uid), []);
  });

  it("taking the last seat auto-declines that weekday in other pending requests only", async () => {
    const host = await student("Hosty");
    const [a, b, c] = [await student("A"), await student("B"), await student("C")];
    const id = await postedSeries(host.uid, { maxRiders: 1 });
    await send(req(a, { seriesId: id, weekdays: ["mon", "wed"] }));
    await send(req(b, { seriesId: id, weekdays: ["mon"] }));
    await send(req(c, { seriesId: id, weekdays: ["mon", "wed"] }));
    await call(host, id, a, "mon", "accept");

    const s = await snap(`series/${id}`);
    assert.deepEqual(s.openSeats, { mon: 0, wed: 1 });
    assert.deepEqual(s.openWeekdays, ["wed"]);
    // B had only Monday: declined (full), schedule entry gone, req: access dropped both ways.
    const rb = await snap(`requests/${rid(id, b.uid)}`);
    assert.equal(rb.days.mon.status, "declined");
    assert.equal(rb.days.mon.declineReason, "full");
    assert.ok(rb.days.mon.declinedAt);
    assert.equal((await snap(`schedules/${b.uid}`)).entries[scheduleEntryKey(id, "mon")], undefined);
    assert.equal((await snap(`profileAccess/${b.uid}`)).viewers[host.uid][reqReason(id)], undefined);
    assert.equal((await snap(`profileAccess/${host.uid}`)).viewers[b.uid][reqReason(id)], undefined);
    assert.deepEqual((await notifs(b.uid)).map((x) => x.id), [`day_auto_declined_full_${id}_mon`]);
    // C keeps Wednesday pending and its req: access.
    const rc = await snap(`requests/${rid(id, c.uid)}`);
    assert.equal(rc.days.mon.declineReason, "full");
    assert.deepEqual(rc.days.wed, { status: "pending" });
    assert.equal((await snap(`profileAccess/${c.uid}`)).viewers[host.uid][reqReason(id)], true);
    // A's Wednesday is untouched.
    assert.deepEqual((await snap(`requests/${rid(id, a.uid)}`)).days.wed, { status: "pending" });
    await assertSeatInvariants(id);
  });

  it("is rejected for no trips left and for a conflict with an accepted weekday", async () => {
    const host = await student();
    const rider = await student();
    const old = await postedSeries(host.uid, { lastDepartureAt: { mon: "2026-11-23T19:00:00Z", wed: "2026-12-16T16:00:00Z" } });
    await send(req(rider, { seriesId: old, weekdays: ["wed"] }));
    // Make Monday requestable, then let its last departure pass.
    await db.doc(`requests/${rid(old, rider.uid)}`).update({ "days.mon": { status: "pending" } });
    await rejects(call(host, old, rider, "mon", "accept"), "failed-precondition", "no-trips-left");

    const host2 = await student();
    const other = await postedSeries(host2.uid, { startDate: "2026-12-01", endDate: "2026-12-20" });
    await send(req(rider, { seriesId: other, weekdays: ["mon"] }));
    await seedAccepted(await postedSeries(host.uid), host.uid, rider.uid, "mon", ["2026-11-30", "2026-12-11"]);
    await rejects(call(host2, other, rider, "mon", "accept"), "failed-precondition", "conflict");
    assert.equal((await snap(`requests/${rid(other, rider.uid)}`)).days.mon.status, "pending");
  });

  it("auto-declines the rider's conflicting pending weekdays in other series, one notification each", async () => {
    const hostA = await student("Alpha");
    const hostB = await student("Bravo");
    const rider = await student("Ryder");
    const a = await postedSeries(hostA.uid, { weekdays: ["mon", "wed"] });
    const b = await postedSeries(hostB.uid, { weekdays: ["mon", "wed"] });
    await send(req(rider, { seriesId: a, weekdays: ["mon"] }));
    await send(req(rider, { seriesId: b, weekdays: ["mon", "wed"] }));
    await call(hostA, a, rider, "mon", "accept");

    const rb = await snap(`requests/${rid(b, rider.uid)}`);
    assert.equal(rb.days.mon.status, "declined");
    assert.equal(rb.days.mon.declineReason, "conflict");
    assert.deepEqual(rb.days.wed, { status: "pending" });
    const sched = await snap(`schedules/${rider.uid}`);
    assert.equal(sched.entries[scheduleEntryKey(b, "mon")], undefined);
    assert.equal(sched.entries[scheduleEntryKey(b, "wed")].state, "pending");
    assert.equal(sched.entries[scheduleEntryKey(a, "mon")].state, "accepted");
    // B still has wed pending, so req: with host B stays.
    assert.equal((await snap(`profileAccess/${rider.uid}`)).viewers[hostB.uid][reqReason(b)], true);
    const n = (await notifs(rider.uid)).filter((x) => x.type === "day_auto_declined_conflict");
    assert.equal(n.length, 1);
    assert.equal(n[0].id, `day_auto_declined_conflict_${b}_mon`);
    assert.match(n[0].body, /Bravo/);
    assert.match(n[0].seriesLine, /Bravo's series from 1 Pickup Way/);
    // Series B seats were never taken.
    assert.deepEqual((await snap(`series/${b}`)).openSeats, { mon: 2, wed: 2 });
  });

  it("back-to-back ranges don't conflict", async () => {
    const hostA = await student();
    const hostB = await student();
    const rider = await student();
    const a = await postedSeries(hostA.uid, { startDate: "2026-11-30", endDate: "2026-12-11" });
    const b = await postedSeries(hostB.uid, { startDate: "2026-12-10", endDate: "2026-12-18" });
    await send(req(rider, { seriesId: a, weekdays: ["mon", "wed"] }));
    await send(req(rider, { seriesId: b, weekdays: ["mon", "wed"] }));
    await call(hostA, a, rider, "mon", "accept");
    await call(hostB, b, rider, "mon", "accept");
    assert.equal((await snap(`requests/${rid(b, rider.uid)}`)).days.mon.status, "accepted");
  });

  it("measures the writes of a heavy accept and stays under the limit", async () => {
    const host = await student();
    const rider = await student();
    const id = await postedSeries(host.uid, { maxRiders: 6, weekdays: ["mon"] });
    for (let i = 0; i < 5; i++) await seedAccepted(id, host.uid, `ph-${id}-${i}`, "mon");
    await db.doc(`series/${id}`).update({ "openSeats.mon": 1 });
    await send(req(rider, { seriesId: id, weekdays: ["mon"] }));
    const others = [];
    for (let i = 0; i < 10; i++) {
      const o = await student();
      await send(req(o, { seriesId: id, weekdays: ["mon"] }));
      others.push(o);
    }
    for (let i = 0; i < 5; i++) {
      const hostC = await student();
      const c = await postedSeries(hostC.uid, { weekdays: ["mon"] });
      await send(req(rider, { seriesId: c, weekdays: ["mon"] }));
    }
    let writes = -1;
    const logger = { info: (m: string, d?: Record<string, unknown>) => { if (d?.["writes"] !== undefined) writes = d["writes"] as number; }, error() {} };
    await decideWith({ logger })(req(host, { requestId: rid(id, rider.uid), weekday: "mon", decision: "accept" }));
    // series 1 + request 1 + 10 other requests + 5 conflicting requests + roster 1
    // + schedules (rider + 10) + access docs + notifications (1 + 10 + 5).
    console.log(`decideRequestDay heavy accept writes: ${writes}`);
    assert.ok(writes > 40 && writes < 500, `writes ${writes}`);
    for (const o of others) assert.equal((await snap(`requests/${rid(id, o.uid)}`)).days.mon.declineReason, "full");
  });
});

describe("decideRequestDay decline", () => {
  it("declines one weekday, keeps seats, drops req: only when nothing is live", async () => {
    const host = await student("Hosty");
    const rider = await student("Ryder");
    const id = await postedSeries(host.uid);
    await send(req(rider, { seriesId: id, weekdays: ["mon", "wed"] }));
    assert.deepEqual(await call(host, id, rider, "mon", "decline"), { status: "declined" });
    let r = await snap(`requests/${rid(id, rider.uid)}`);
    assert.equal(r.days.mon.status, "declined");
    assert.equal(r.days.mon.declineReason, "host");
    assert.ok(r.days.mon.declinedAt);
    assert.equal((await snap(`schedules/${rider.uid}`)).entries[scheduleEntryKey(id, "mon")], undefined);
    assert.deepEqual((await snap(`series/${id}`)).openSeats, { mon: 2, wed: 2 });
    assert.equal((await snap(`profileAccess/${rider.uid}`)).viewers[host.uid][reqReason(id)], true);

    await call(host, id, rider, "wed", "decline");
    r = await snap(`requests/${rid(id, rider.uid)}`);
    // No day pending or accepted: the request leaves the host's pending list (derived) and access ends.
    assert.ok(Object.values(r.days).every((d: any) => d.status !== "pending" && d.status !== "accepted"));
    assert.equal((await snap(`profileAccess/${rider.uid}`)).viewers[host.uid][reqReason(id)], undefined);
    assert.equal((await snap(`profileAccess/${host.uid}`)).viewers[rider.uid][reqReason(id)], undefined);
    assert.deepEqual((await notifs(rider.uid)).map((x) => x.id).sort(), [`day_declined_${id}_mon`, `day_declined_${id}_wed`]);
    assert.deepEqual((await notifs(host.uid)).map((x) => x.type), ["request_new"]);
  });

  it("an accepted day keeps the request on the list after the rest are decided", async () => {
    const host = await student();
    const rider = await student();
    const id = await postedSeries(host.uid);
    await send(req(rider, { seriesId: id, weekdays: ["mon", "wed"] }));
    await call(host, id, rider, "mon", "accept");
    await call(host, id, rider, "wed", "decline");
    assert.equal((await snap(`profileAccess/${rider.uid}`)).viewers[host.uid][reqReason(id)], true);
  });
});

describe("decideRequestDay errors", () => {
  it("rejects bad input", async () => {
    const host = await student();
    const good = `${"a".repeat(20)}_x`;
    const bad = async (data: unknown, reason: string) => rejects(decide(req(host, data)), "invalid-argument", reason);
    for (const requestId of [undefined, "", 5, "short_x", `${"a".repeat(20)}x`]) {
      await bad({ requestId, weekday: "mon", decision: "accept" }, "request-id-invalid");
    }
    for (const weekday of [undefined, "xyz", 1]) await bad({ requestId: good, weekday, decision: "accept" }, "weekday-invalid");
    for (const decision of [undefined, "maybe", "ACCEPT"]) await bad({ requestId: good, weekday: "mon", decision }, "decision-invalid");
    await rejects(decide(req(undefined, { requestId: good, weekday: "mon", decision: "accept" })), "unauthenticated");
  });

  it("not-found, not the host, series not active, day not requested, day not pending", async () => {
    const host = await student();
    const rider = await student();
    const stranger = await student();
    const id = await postedSeries(host.uid);
    await rejects(call(host, id, rider, "mon", "accept"), "not-found");
    await send(req(rider, { seriesId: id, weekdays: ["mon"] }));
    await rejects(call(stranger, id, rider, "mon", "accept"), "not-found");
    await rejects(call(rider, id, rider, "mon", "accept"), "not-found");
    await rejects(call(host, id, rider, "wed", "accept"), "failed-precondition", "day-not-requested");

    await call(host, id, rider, "mon", "accept");
    for (const decision of ["accept", "decline"]) await rejects(call(host, id, rider, "mon", decision), "failed-precondition", "day-not-pending");

    const host2 = await student();
    const rider2 = await student();
    const id2 = await postedSeries(host2.uid);
    await send(req(rider2, { seriesId: id2, weekdays: ["mon", "wed"] }));
    await call(host2, id2, rider2, "wed", "decline");
    for (const decision of ["accept", "decline"]) await rejects(call(host2, id2, rider2, "wed", decision), "failed-precondition", "day-not-pending");
    await db.doc(`series/${id2}`).update({ status: "cancelled" });
    await rejects(call(host2, id2, rider2, "mon", "accept"), "failed-precondition", "series-not-active");
  });

  it("answers a non-host identically for an existing and a missing request (no existence oracle)", async () => {
    const host = await student();
    const rider = await student();
    const ghost = await student();
    const stranger = await student();
    const id = await postedSeries(host.uid);
    await send(req(rider, { seriesId: id, weekdays: ["mon"] }));
    const shape = async (p: Promise<unknown>) => {
      try { await p; } catch (e) {
        const err = e as { code?: string; message?: string; details?: unknown };
        return { code: err.code, message: err.message, details: err.details };
      }
      assert.fail("expected a rejection");
    };
    const existing = await shape(call(stranger, id, rider, "mon", "accept"));
    const missing = await shape(call(stranger, id, ghost, "mon", "accept"));
    assert.deepEqual(existing, missing);
    assert.equal(existing.code, "not-found");
    assert.equal(existing.details, undefined);
  });

  it("uses the host from the series, not the request copy", async () => {
    const host = await student();
    const rider = await student();
    const imposter = await student();
    const id = await postedSeries(host.uid);
    await send(req(rider, { seriesId: id, weekdays: ["mon"] }));
    await db.doc(`requests/${rid(id, rider.uid)}`).update({ hostId: imposter.uid });
    await rejects(call(imposter, id, rider, "mon", "accept"), "not-found");
    await call(host, id, rider, "mon", "accept");
  });

  it("internal: a missing host profile, and a roster already at the cap", async () => {
    const host = await student();
    const rider = await student();
    const id = await postedSeries(host.uid, { maxRiders: 6, weekdays: ["mon"] });
    await send(req(rider, { seriesId: id, weekdays: ["mon"] }));
    for (let i = 0; i < 6; i++) await seedAccepted(id, host.uid, `cap-${id}-${i}`, "mon");
    await db.doc(`series/${id}`).update({ "openSeats.mon": 1 });
    await rejects(call(host, id, rider, "mon", "accept"), "internal");
    assert.equal((await snap(`requests/${rid(id, rider.uid)}`)).days.mon.status, "pending");

    await db.doc(`profiles/${host.uid}`).delete();
    await rejects(call(host, id, rider, "mon", "decline"), "internal");
  });

  it("the write guard throws before anything is written", async () => {
    const plan: SeatPlan = {
      series: null, requestDays: [], schedule: [], roster: [], access: [], hostedDrops: [],
      notifications: Array.from({ length: 501 }, (_, i) => ({
        recipientUid: `u${i}`,
        event: { type: "day_declined" as const, seriesId: "S1", series: { hostName: { firstName: "A", lastName: "B" }, pickupSpotName: "x" }, weekday: "mon" as Weekday },
      })),
    };
    await assert.rejects(db.runTransaction(async (tx) => { applySeatPlan(tx, db, plan); }), SeatWriteLimitError);
    assert.equal((await db.collection("users/u0/notifications").get()).size, 0);
  });
});

describe("decideRequestDay privacy", () => {
  it("no address or email reaches a notification or a log", async () => {
    const host = await student("Hosty");
    const rider = await student("Ryder");
    const rider2 = await student("Rita");
    for (const s of [host, rider, rider2]) {
      await db.doc(`privateDetails/${s.uid}`).set({ startingAddress: { text: "999 Secret Starting Rd", placeId: "z", lat: 3, lng: 4 }, updatedAt: Timestamp.now() });
      await db.doc(`users/${s.uid}`).set({ email: `${s.uid}@calbaptist.edu`, createdAt: Timestamp.now() });
    }
    const id = await postedSeries(host.uid, { maxRiders: 1 });
    await send(req(rider, { seriesId: id, weekdays: ["mon", "wed"] }));
    await send(req(rider2, { seriesId: id, weekdays: ["mon"] }));
    const lines: string[] = [];
    const logger = { info: (m: string, d?: unknown) => lines.push(JSON.stringify([m, d])), error: (m: string, d?: unknown) => lines.push(JSON.stringify([m, d])) };
    const h = decideWith({ logger });
    await h(req(host, { requestId: rid(id, rider.uid), weekday: "mon", decision: "accept" }));
    await h(req(host, { requestId: rid(id, rider.uid), weekday: "wed", decision: "decline" }));
    await assert.rejects(h(req(host, { requestId: rid(id, rider.uid), weekday: "wed", decision: "decline" })));
    const all = JSON.stringify([...(await notifs(rider.uid)), ...(await notifs(rider2.uid)), ...(await notifs(host.uid)), lines]);
    assert.ok(!all.includes("Secret Starting"));
    assert.ok(!all.includes("@calbaptist.edu"));
    assert.ok(lines.length >= 1);
  });
});
