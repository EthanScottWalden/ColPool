// Emulator tests for removeRiderDay (#41) and leaveRequest (#42), ADR 0014. Made-up data only.
import { describe, it } from "node:test";
import assert from "node:assert/strict";
import { coReason, reqReason, scheduleEntryKey } from "../../src/shared/schema/keys.ts";
import { requestId } from "../../src/shared/schema/request.ts";
import type { Weekday } from "../../src/shared/schema/weekday.ts";
import {
  assertSeatInvariants, db, decide, leave, leaveWith, notifs, postedSeries, rejects, remove, removeWith, req, seedAccepted, send, snap, student,
  type Auth,
} from "../helpers/seats.ts";

const rid = requestId;
type S = NonNullable<Auth>;

/** A host, a series and riders who asked for `days` and were accepted on `accepted` of them. */
async function scene(o: { weekdays?: Weekday[]; maxRiders?: number; riders?: number; days?: Weekday[]; accepted?: Weekday[] } = {}) {
  const weekdays = o.weekdays ?? (["mon", "wed"] as Weekday[]);
  const host = await student("Hosty");
  const riders: S[] = [];
  for (let i = 0; i < (o.riders ?? 1); i++) riders.push(await student(`Ryder${"ab"[i] ?? "z"}`));
  const id = await postedSeries(host.uid, { weekdays, maxRiders: o.maxRiders ?? 2 });
  for (const r of riders) {
    await send(req(r, { seriesId: id, weekdays: o.days ?? weekdays }));
    for (const wd of o.accepted ?? []) await decide(req(host, { requestId: rid(id, r.uid), weekday: wd, decision: "accept" }));
  }
  return { host, riders, id };
}
const viewer = async (owner: S, v: S, reason: string) => (await snap(`profileAccess/${owner.uid}`))?.viewers?.[v.uid]?.[reason];
const rm = (host: Auth, id: string, rider: S, weekday: string) => remove(req(host, { requestId: rid(id, rider.uid), weekday }));
const lv = (rider: Auth, id: string, target: unknown) => leave(req(rider, { seriesId: id, target }));

describe("removeRiderDay", () => {
  it("removes one weekday: reopens the seat, stamps it, drops co: and req:, tells only the rider", async () => {
    const lines: string[] = [];
    const logger = { info: (m: string, d?: object) => lines.push(m + JSON.stringify(d)), error: (m: string, d?: object) => lines.push(m + JSON.stringify(d)) };
    const { host, riders: [a, b], id } = await scene({ riders: 2, days: ["mon"], accepted: ["mon"] });
    assert.deepEqual((await snap(`series/${id}`)).openWeekdays, ["wed"]);
    assert.equal(await viewer(a!, b!, coReason(id, "mon")), true);

    assert.deepEqual(await removeWith({ logger })(req(host, { requestId: rid(id, a!.uid), weekday: "mon" })), { status: "removed" });
    const s = await snap(`series/${id}`);
    assert.deepEqual(s.openSeats, { mon: 1, wed: 2 });
    assert.deepEqual(s.openWeekdays, ["mon", "wed"]);
    const r = await snap(`requests/${rid(id, a!.uid)}`);
    assert.equal(r.days.mon.status, "removed");
    assert.ok(r.days.mon.removedAt);
    assert.ok(r.days.mon.acceptedAt, "acceptedAt is kept");
    assert.equal((await snap(`schedules/${a!.uid}`)).entries[scheduleEntryKey(id, "mon")], undefined);
    assert.deepEqual((await snap(`series/${id}/rosters/mon`)).riderIds, [b!.uid]);
    assert.equal(await viewer(a!, b!, coReason(id, "mon")), undefined);
    assert.equal(await viewer(b!, a!, coReason(id, "mon")), undefined);
    assert.equal(await viewer(a!, host, reqReason(id)), undefined);
    assert.equal(await viewer(host, a!, reqReason(id)), undefined);
    // b is untouched.
    assert.equal(await viewer(b!, host, reqReason(id)), true);

    const mine = (await notifs(a!.uid)).find((n) => n.type === "rider_removed");
    assert.equal(mine.id, `rider_removed_${id}_mon`);
    assert.equal(mine.title, "Removed from Monday");
    assert.equal(mine.body, "Hosty Person removed you from their series on Monday.");
    assert.equal((await notifs(host.uid)).filter((n) => n.type !== "request_new").length, 0, "the host gets no notification");
    assert.ok(!JSON.stringify([...(await notifs(a!.uid))]).includes("@") && !lines.join().includes("@"));
    await assertSeatInvariants(id);
  });

  it("keeps access while another reason applies (another accepted weekday), drops only that weekday's co:", async () => {
    const { host, riders: [a, b], id } = await scene({ riders: 2, days: ["mon", "wed"], accepted: ["mon", "wed"] });
    await rm(host, id, a!, "mon");
    assert.equal(await viewer(a!, host, reqReason(id)), true);
    assert.equal(await viewer(a!, b!, coReason(id, "mon")), undefined);
    assert.equal(await viewer(a!, b!, coReason(id, "wed")), true);
    await assertSeatInvariants(id);
  });

  it("answers a missing request and a non-host caller with the same not-found", async () => {
    const { riders: [a], id } = await scene({ days: ["mon"], accepted: ["mon"] });
    const stranger = await student();
    const other = await student();
    const ghost = rid(id, other.uid);
    const grab = (p: Promise<unknown>) => p.then(() => assert.fail("should reject"), (e: any) => ({ code: e.code, message: e.message, details: e.details }));
    const missing = await grab(remove(req(stranger, { requestId: ghost, weekday: "mon" })));
    const notHost = await grab(remove(req(stranger, { requestId: rid(id, a!.uid), weekday: "mon" })));
    const asRider = await grab(remove(req(a, { requestId: rid(id, a!.uid), weekday: "mon" })));
    assert.deepEqual(missing, notHost);
    assert.deepEqual(asRider, notHost);
    assert.equal(missing.code, "not-found");
    assert.equal(missing.details, undefined);
    assert.equal((await snap(`requests/${rid(id, a!.uid)}`)).days.mon.status, "accepted");
  });

  it("refuses bad input, a cancelled series, an unrequested day and a day that is not accepted", async () => {
    const { host, riders: [a], id } = await scene({ days: ["mon", "wed"], accepted: ["mon"] });
    await rejects(remove(req(host, { requestId: "!", weekday: "mon" })), "invalid-argument", "request-id-invalid");
    await rejects(remove(req(host, { requestId: rid(id, a!.uid), weekday: "xyz" })), "invalid-argument", "weekday-invalid");
    await rejects(rm(host, id, a!, "wed"), "failed-precondition", "day-not-accepted");
    await rejects(rm(host, id, a!, "fri"), "failed-precondition", "day-not-requested");
    await db.doc(`series/${id}`).update({ status: "cancelled" });
    await rejects(rm(host, id, a!, "mon"), "failed-precondition", "series-not-active");
    await db.doc(`series/${id}`).update({ status: "ended" });
    await rejects(rm(host, id, a!, "mon"), "failed-precondition", "series-not-active");
  });

  it("is final: the rider can't be accepted, removed or leave that day again", async () => {
    const { host, riders: [a], id } = await scene({ days: ["mon"], accepted: ["mon"] });
    await rm(host, id, a!, "mon");
    await rejects(rm(host, id, a!, "mon"), "failed-precondition", "day-not-accepted");
    await rejects(decide(req(host, { requestId: rid(id, a!.uid), weekday: "mon", decision: "accept" })), "failed-precondition", "day-not-pending");
    await rejects(lv(a, id, { weekday: "mon", action: "leave" }), "failed-precondition", "day-not-accepted");
    await rejects(lv(a, id, "all"), "failed-precondition", "nothing-to-end");
    assert.equal((await snap(`series/${id}`)).openSeats.mon, 2, "the seat reopened once");
  });
});

describe("leaveRequest", () => {
  it("leaves an accepted weekday: reopens the seat, keeps acceptedAt, tells only the host", async () => {
    const { host, riders: [a, b], id } = await scene({ riders: 2, days: ["mon"], accepted: ["mon"] });
    assert.deepEqual(await lv(a, id, { weekday: "mon", action: "leave" }), { days: { mon: "left" } });
    const s = await snap(`series/${id}`);
    assert.deepEqual(s.openSeats, { mon: 1, wed: 2 });
    assert.deepEqual(s.openWeekdays, ["mon", "wed"]);
    const r = await snap(`requests/${rid(id, a!.uid)}`);
    assert.equal(r.days.mon.status, "left");
    assert.ok(r.days.mon.leftAt && r.days.mon.acceptedAt);
    assert.deepEqual((await snap(`series/${id}/rosters/mon`)).riderIds, [b!.uid]);
    assert.equal(await viewer(a!, b!, coReason(id, "mon")), undefined);
    assert.equal(await viewer(b!, a!, coReason(id, "mon")), undefined);
    assert.equal(await viewer(a!, host, reqReason(id)), undefined);

    const n = (await notifs(host.uid)).find((x) => x.type === "rider_left");
    assert.equal(n.id, `rider_left_${id}_${a!.uid}_mon`);
    assert.equal(n.title, "Rider left");
    assert.equal(n.body, "Rydera Person left your series on Monday. A seat opened up.");
    assert.equal((await notifs(a!.uid)).filter((x) => x.type === "rider_left").length, 0);
    await assertSeatInvariants(id);
  });

  it("withdraws a pending weekday: no seat change, host told, req: kept while another day is live", async () => {
    const { host, riders: [a], id } = await scene({ days: ["mon", "wed"], accepted: ["mon"] });
    const before = await snap(`series/${id}`);
    assert.deepEqual(await lv(a, id, { weekday: "wed", action: "withdraw" }), { days: { wed: "withdrawn" } });
    assert.deepEqual((await snap(`series/${id}`)).openSeats, before.openSeats);
    const r = await snap(`requests/${rid(id, a!.uid)}`);
    assert.equal(r.days.wed.status, "withdrawn");
    assert.ok(r.days.wed.withdrawnAt);
    assert.equal((await snap(`schedules/${a!.uid}`)).entries[scheduleEntryKey(id, "wed")], undefined);
    assert.equal(await viewer(a!, host, reqReason(id)), true);
    const n = (await notifs(host.uid)).find((x) => x.type === "request_withdrawn");
    assert.equal(n.body, "Rydera Person withdrew their request for Wednesday.");
    await assertSeatInvariants(id);
  });

  it("'all' with mixed days: one rider_left and one request_withdrawn, each listing its days", async () => {
    const { host, riders: [a], id } = await scene({ weekdays: ["mon", "tue", "wed", "thu"], days: ["mon", "tue", "wed", "thu"], maxRiders: 1 });
    for (const wd of ["mon", "tue"]) await decide(req(host, { requestId: rid(id, a!.uid), weekday: wd, decision: "accept" }));
    assert.deepEqual((await snap(`series/${id}`)).openWeekdays, ["wed", "thu"]);
    assert.deepEqual(await lv(a, id, "all"), { days: { mon: "left", tue: "left", wed: "withdrawn", thu: "withdrawn" } });
    const s = await snap(`series/${id}`);
    assert.deepEqual(s.openSeats, { mon: 1, tue: 1, wed: 1, thu: 1 });
    assert.deepEqual(s.openWeekdays, ["mon", "tue", "wed", "thu"], "full weekdays reopened");
    assert.equal(await viewer(a!, host, reqReason(id)), undefined);
    const hostNotes = (await notifs(host.uid)).filter((x) => x.type !== "request_new");
    assert.equal(hostNotes.length, 2);
    const left = hostNotes.find((x) => x.type === "rider_left");
    const wd = hostNotes.find((x) => x.type === "request_withdrawn");
    assert.deepEqual(left.weekdays, ["mon", "tue"]);
    assert.equal(left.body, "Rydera Person left your series on Monday and Tuesday. Seats opened up.");
    assert.deepEqual(wd.weekdays, ["wed", "thu"]);
    assert.equal(wd.body, "Rydera Person withdrew their request for Wednesday and Thursday.");
    await assertSeatInvariants(id);
  });

  it("'all' with only pending days sends one request_withdrawn; a single day sends one", async () => {
    const { host, riders: [a], id } = await scene({ days: ["mon", "wed"] });
    assert.deepEqual(await lv(a, id, "all"), { days: { mon: "withdrawn", wed: "withdrawn" } });
    const types = (await notifs(host.uid)).map((x) => x.type).sort();
    assert.deepEqual(types, ["request_new", "request_withdrawn"]);
    await rejects(lv(a, id, "all"), "failed-precondition", "nothing-to-end");
  });

  it("'all-accepted' leaves only accepted days: one rider_left, pending days untouched", async () => {
    const { host, riders: [a], id } = await scene({ weekdays: ["mon", "tue", "wed", "thu"], days: ["mon", "tue", "wed", "thu"], maxRiders: 1 });
    for (const wd of ["mon", "tue"]) await decide(req(host, { requestId: rid(id, a!.uid), weekday: wd, decision: "accept" }));
    assert.deepEqual(await lv(a, id, "all-accepted"), { days: { mon: "left", tue: "left" } });
    const r = await snap(`requests/${rid(id, a!.uid)}`);
    assert.equal(r.days.wed.status, "pending");
    assert.equal(r.days.thu.status, "pending");
    assert.deepEqual((await snap(`series/${id}`)).openWeekdays, ["mon", "tue", "wed", "thu"]);
    assert.equal(await viewer(a!, host, reqReason(id)), true, "req: kept while pending days remain");
    const notes = (await notifs(host.uid)).filter((x) => x.type !== "request_new");
    assert.equal(notes.length, 1);
    assert.equal(notes[0].type, "rider_left");
    assert.deepEqual(notes[0].weekdays, ["mon", "tue"]);
    await assertSeatInvariants(id);
    await rejects(lv(a, id, "all-accepted"), "failed-precondition", "nothing-to-end");
  });

  it("'all-pending' withdraws only pending days: one request_withdrawn, accepted days untouched", async () => {
    const { host, riders: [a, b], id } = await scene({ riders: 2, weekdays: ["mon", "tue", "wed", "thu"], days: ["mon", "tue", "wed", "thu"], maxRiders: 2 });
    for (const wd of ["mon", "tue"]) await decide(req(host, { requestId: rid(id, a!.uid), weekday: wd, decision: "accept" }));
    assert.deepEqual(await lv(a, id, "all-pending"), { days: { wed: "withdrawn", thu: "withdrawn" } });
    const r = await snap(`requests/${rid(id, a!.uid)}`);
    assert.equal(r.days.mon.status, "accepted");
    assert.equal(r.days.tue.status, "accepted");
    assert.deepEqual((await snap(`series/${id}/rosters/mon`)).riderIds, [a!.uid]);
    assert.equal(await viewer(a!, host, reqReason(id)), true);
    void b;
    const notes = (await notifs(host.uid)).filter((x) => x.type !== "request_new");
    assert.equal(notes.length, 1);
    assert.equal(notes[0].type, "request_withdrawn");
    assert.deepEqual(notes[0].weekdays, ["wed", "thu"]);
    await assertSeatInvariants(id);
    await rejects(lv(a, id, "all-pending"), "failed-precondition", "nothing-to-end");
  });

  it("'all-accepted' drops co: and then req: once nothing is live; the new targets refuse like 'all'", async () => {
    const { host, riders: [a, b], id } = await scene({ riders: 2, days: ["mon"], accepted: ["mon"] });
    assert.deepEqual(await lv(a, id, "all-accepted"), { days: { mon: "left" } });
    assert.equal(await viewer(a!, b!, coReason(id, "mon")), undefined);
    assert.equal(await viewer(b!, a!, coReason(id, "mon")), undefined);
    assert.equal(await viewer(a!, host, reqReason(id)), undefined);
    const stranger = await student("Stranger");
    await rejects(lv(stranger, id, "all-accepted"), "not-found");
    await rejects(lv(stranger, id, "all-pending"), "not-found");
    await db.doc(`series/${id}`).update({ status: "cancelled" });
    await rejects(lv(b, id, "all-accepted"), "failed-precondition", "series-not-active");
    await rejects(lv(b, id, "all-pending"), "failed-precondition", "series-not-active");
  });

  it("refuses bad input and wrong states", async () => {
    const { riders: [a], id } = await scene({ days: ["mon", "wed"], accepted: ["mon"] });
    await rejects(lv(a, "!", "all"), "invalid-argument", "series-id-invalid");
    await rejects(lv(a, id, { weekday: "xyz", action: "leave" }), "invalid-argument", "weekday-invalid");
    await rejects(lv(a, id, { weekday: "mon", action: "quit" }), "invalid-argument", "action-invalid");
    await rejects(lv(a, id, "everything"), "invalid-argument", "weekday-invalid");
    await rejects(lv(a, id, { weekday: "wed", action: "leave" }), "failed-precondition", "day-not-accepted");
    await rejects(lv(a, id, { weekday: "mon", action: "withdraw" }), "failed-precondition", "day-not-pending");
    await rejects(lv(a, id, { weekday: "fri", action: "leave" }), "failed-precondition", "day-not-requested");
    await db.doc(`series/${id}`).update({ status: "cancelled" });
    await rejects(lv(a, id, "all"), "failed-precondition", "series-not-active");
  });

  it("answers a caller with no request with not-found, and can only touch the caller's own request", async () => {
    const { riders: [a], id } = await scene({ days: ["mon"], accepted: ["mon"] });
    const stranger = await student();
    await rejects(lv(stranger, id, "all"), "not-found");
    await rejects(lv(stranger, id, { weekday: "mon", action: "leave" }), "not-found");
    assert.equal((await snap(`requests/${rid(id, a!.uid)}`)).days.mon.status, "accepted");
  });

  it("is final: a left or withdrawn day can't be left, withdrawn or accepted again", async () => {
    const { host, riders: [a], id } = await scene({ days: ["mon", "wed"], accepted: ["mon"] });
    await lv(a, id, "all");
    await rejects(lv(a, id, { weekday: "mon", action: "leave" }), "failed-precondition", "day-not-accepted");
    await rejects(lv(a, id, { weekday: "wed", action: "withdraw" }), "failed-precondition", "day-not-pending");
    await rejects(decide(req(host, { requestId: rid(id, a!.uid), weekday: "wed", decision: "accept" })), "failed-precondition", "day-not-pending");
    await rejects(decide(req(host, { requestId: rid(id, a!.uid), weekday: "mon", decision: "accept" })), "failed-precondition", "day-not-pending");
  });

  it("leave is allowed after the series' last departure of the day (no time cutoff)", async () => {
    const host = await student();
    const a = await student();
    const id = await postedSeries(host.uid, { weekdays: ["mon"] });
    await seedAccepted(id, host.uid, a.uid, "mon");
    await db.doc(`series/${id}`).update({ "openSeats.mon": 1 });
    await db.doc(`series/${id}`).update({ lastDepartureAt: { mon: new Date("2026-11-02T16:00:00Z") } });
    assert.deepEqual(await lv(a, id, { weekday: "mon", action: "leave" }), { days: { mon: "left" } });
  });

  it("logs no names, emails or addresses", async () => {
    const lines: string[] = [];
    const logger = { info: (m: string, d?: object) => lines.push(m + JSON.stringify(d)), error: (m: string, d?: object) => lines.push(m + JSON.stringify(d)) };
    const { riders: [a], id } = await scene({ days: ["mon"], accepted: ["mon"] });
    await leaveWith({ logger })(req(a, { seriesId: id, target: "all" }));
    const text = lines.join("\n");
    assert.ok(text.includes("leave-request complete"));
    for (const bad of ["@", "Ryder", "Pickup"]) assert.ok(!text.includes(bad), bad);
  });
});
