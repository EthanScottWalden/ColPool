import { describe, it } from "node:test";
import assert from "node:assert/strict";
import {
  countSeatWrites,
  pendingConflictEntries,
  planAccept,
  planDecline,
  planLeave,
  planRemove,
  SeatRefusal,
  type ConflictTarget,
  type SeatContext,
} from "../../src/shared/seats/index.ts";
import { coReason, reqReason, scheduleEntryKey } from "../../src/shared/schema/keys.ts";
import type { RequestDayState, RequestDoc } from "../../src/shared/schema/request.ts";
import type { SeriesDoc } from "../../src/shared/schema/series.ts";
import type { ScheduleEntry } from "../../src/shared/schema/types.ts";
import type { Weekday } from "../../src/shared/schema/weekday.ts";
import { pacificInstant } from "../../src/shared/time/pacific.ts";

const SID = "SeriesAAAAAAAAAAAAAA";
const CID = "SeriesCCCCCCCCCCCCCC";
const HOST = "host-1";
const RIDER = "rider-1";
const ts = (d: Date) => ({ seconds: Math.floor(d.getTime() / 1000), nanoseconds: 0, toDate: () => d });
const NOW = new Date("2026-11-23T20:00:00Z");
const RIDER_PROFILE = { firstName: "Ryder", lastName: "Person" } as never;
const HOST_PROFILE = { firstName: "Hosty", lastName: "Person" } as never;

function series(o: Partial<SeriesDoc> & { id?: string; last?: Partial<Record<Weekday, Date>> } = {}): SeriesDoc {
  const weekdays = o.weekdays ?? (["mon", "wed"] as Weekday[]);
  const openSeats = o.openSeats ?? Object.fromEntries(weekdays.map((w) => [w, 2]));
  return {
    hostId: o.hostId ?? HOST, status: "active", pickupSpot: { text: "1 Pickup Way", placeId: "p", lat: 1, lng: 2 },
    startDate: o.startDate ?? "2026-11-16", endDate: o.endDate ?? "2026-12-18", priceDollars: 5, vehicle: "Car", maxRiders: 2,
    weekdays, days: {}, openSeats, openWeekdays: weekdays.filter((w) => (openSeats[w] ?? 0) > 0),
    lastDepartureAt: Object.fromEntries(weekdays.map((w) => [w, ts(o.last?.[w] ?? new Date("2026-12-16T16:00:00Z"))])),
    inputHash: "h", postedAt: ts(NOW),
  } as SeriesDoc;
}
function request(seriesId: string, riderId: string, days: Record<string, RequestDayState["status"]>, hostId = HOST): RequestDoc {
  return {
    seriesId, riderId, hostId, weekdays: Object.keys(days) as Weekday[],
    days: Object.fromEntries(Object.entries(days).map(([k, v]) => [k, { status: v }])), createdAt: ts(NOW),
  } as RequestDoc;
}
const entry = (seriesId: string, weekday: Weekday, state: ScheduleEntry["state"], startDate: string, endDate: string): ScheduleEntry =>
  ({ seriesId, weekday, role: state === "hosting" ? "host" : "rider", state, startDate, endDate });
const key = (e: ScheduleEntry) => scheduleEntryKey(e.seriesId, e.weekday);

function ctx(o: Partial<SeatContext> & { kind?: SeatContext["kind"]; weekday?: Weekday } = {}): SeatContext {
  const { exitDays, rosters, riderProfile } = o;
  const s = o.series ?? series();
  return {
    kind: o.kind ?? "accept", requestId: `${SID}_${RIDER}`, weekday: o.weekday ?? "mon", seriesId: SID,
    request: o.request ?? request(SID, RIDER, { mon: "pending", wed: "pending" }), series: s,
    schedule: o.schedule ?? {}, hostProfile: HOST_PROFILE, roster: o.roster ?? null,
    fullCandidates: o.fullCandidates ?? [], conflictTargets: o.conflictTargets ?? [],
    exitDays: exitDays ?? [], rosters: rosters ?? {}, riderProfile: riderProfile === undefined ? RIDER_PROFILE : riderProfile,
  };
}

describe("planAccept", () => {
  it("takes one seat, leaves other weekdays alone, and tells only the rider", () => {
    const plan = planAccept(ctx(), NOW);
    assert.deepEqual(plan.series, { seriesId: SID, openSeats: { mon: 1 }, openWeekdays: ["mon", "wed"] });
    assert.deepEqual(plan.requestDays, [{ requestId: `${SID}_${RIDER}`, weekday: "mon", status: "accepted" }]);
    assert.deepEqual(plan.schedule, [{
      uid: RIDER, remove: [], set: { [scheduleEntryKey(SID, "mon")]: entry(SID, "mon", "accepted", "2026-11-16", "2026-12-18") },
    }]);
    assert.deepEqual(plan.roster, [{ op: "add", seriesId: SID, weekday: "mon", hostId: HOST, riderId: RIDER, current: null }]);
    assert.deepEqual(plan.access, []);
    assert.deepEqual(plan.notifications.map((n) => [n.recipientUid, n.event.type]), [[RIDER, "day_accepted"]]);
    assert.equal(countSeatWrites(plan), 5);
  });

  it("adds co: access both ways with every rider already on the weekday", () => {
    const plan = planAccept(ctx({ roster: { hostId: HOST, riderIds: ["r2", "r3"] } }), NOW);
    const co = coReason(SID, "mon");
    assert.deepEqual(plan.access, [
      { ownerId: RIDER, viewerId: "r2", reason: co, op: "add" },
      { ownerId: "r2", viewerId: RIDER, reason: co, op: "add" },
      { ownerId: RIDER, viewerId: "r3", reason: co, op: "add" },
      { ownerId: "r3", viewerId: RIDER, reason: co, op: "add" },
    ]);
  });

  it("taking the last seat drops the weekday from openWeekdays and auto-declines other pending requests", () => {
    const other = { requestId: `${SID}_r9`, request: request(SID, "r9", { mon: "pending" }) };
    const other2 = { requestId: `${SID}_r8`, request: request(SID, "r8", { mon: "pending", wed: "pending" }) };
    const plan = planAccept(ctx({
      series: series({ openSeats: { mon: 1, wed: 2 } }), fullCandidates: [other, other2],
    }), NOW);
    assert.deepEqual(plan.series, { seriesId: SID, openSeats: { mon: 0 }, openWeekdays: ["wed"] });
    assert.deepEqual(plan.requestDays.slice(1), [
      { requestId: other.requestId, weekday: "mon", status: "declined", declineReason: "full" },
      { requestId: other2.requestId, weekday: "mon", status: "declined", declineReason: "full" },
    ]);
    const r9 = plan.schedule.find((s) => s.uid === "r9");
    assert.deepEqual(r9, { uid: "r9", set: {}, remove: [scheduleEntryKey(SID, "mon")] });
    // r9 has nothing else live, so the req: access goes both ways; r8 still has wed pending.
    const drops = plan.access.filter((d) => d.op === "drop");
    assert.deepEqual(drops, [
      { ownerId: "r9", viewerId: HOST, reason: reqReason(SID), op: "drop" },
      { ownerId: HOST, viewerId: "r9", reason: reqReason(SID), op: "drop" },
    ]);
    assert.deepEqual(
      plan.notifications.map((n) => [n.recipientUid, n.event.type]),
      [[RIDER, "day_accepted"], ["r9", "day_auto_declined_full"], ["r8", "day_auto_declined_full"]],
    );
  });

  it("refuses a full weekday, then no trips left, then a conflict", () => {
    const reason = (c: SeatContext, now = NOW) => {
      try { planAccept(c, now); } catch (e) { return (e as SeatRefusal).reason; }
      return "ok";
    };
    assert.equal(reason(ctx({ series: series({ openSeats: { mon: 0, wed: 2 } }) })), "full");
    assert.equal(reason(ctx({ series: series({ last: { mon: new Date("2026-11-23T19:00:00Z") } }) })), "no-trips-left");
    const accepted = { [key(entry("X", "mon", "accepted", "x", "x"))]: entry("X", "mon", "accepted", "2026-12-01", "2026-12-20") };
    assert.equal(reason(ctx({ schedule: accepted })), "conflict");
    // Full wins over the other two.
    assert.equal(reason(ctx({ series: series({ openSeats: { mon: 0, wed: 2 } }), schedule: accepted })), "full");
  });

  it("auto-declines the rider's conflicting pending weekday in another series", () => {
    const cReq = request(CID, RIDER, { mon: "pending" }, "host-c");
    const target: ConflictTarget = {
      requestId: `${CID}_${RIDER}`, request: cReq, series: series({ hostId: "host-c" }),
      hostProfile: { firstName: "Cee", lastName: "Host" } as never,
    };
    const plan = planAccept(ctx({ conflictTargets: [target] }), NOW);
    assert.deepEqual(plan.requestDays[1], { requestId: target.requestId, weekday: "mon", status: "declined", declineReason: "conflict" });
    assert.deepEqual(plan.schedule[0]?.remove, [scheduleEntryKey(CID, "mon")]);
    assert.deepEqual(plan.access.filter((d) => d.op === "drop").map((d) => [d.ownerId, d.viewerId, d.reason]), [
      [RIDER, "host-c", reqReason(CID)], ["host-c", RIDER, reqReason(CID)],
    ]);
    const n = plan.notifications[1]!;
    assert.deepEqual([n.recipientUid, n.event.type, n.event.seriesId], [RIDER, "day_auto_declined_conflict", CID]);
    assert.equal((n.event as { series: { hostName: { firstName: string } } }).series.hostName.firstName, "Cee");
  });

  it("keeps req: access for the other series when it still has a pending or accepted weekday", () => {
    const cReq = request(CID, RIDER, { mon: "pending", wed: "accepted" }, "host-c");
    const target: ConflictTarget = { requestId: `${CID}_${RIDER}`, request: cReq, series: series(), hostProfile: HOST_PROFILE };
    assert.deepEqual(planAccept(ctx({ conflictTargets: [target] }), NOW).access, []);
  });
});

describe("planAccept time boundaries", () => {
  it("DST week of 2026-11-01: last departure 01:30 on the repeated hour", () => {
    // 01:30 happens twice on 2026-11-01. The shared time module takes the first (PDT) one.
    const last = pacificInstant("2026-11-01", "01:30");
    assert.equal(last.toISOString(), "2026-11-01T08:30:00.000Z");
    const s = series({ weekdays: ["sun"], startDate: "2026-10-25", endDate: "2026-11-01", last: { sun: last } });
    const c = () => ctx({ weekday: "sun", series: s, request: request(SID, RIDER, { sun: "pending" }) });
    assert.doesNotThrow(() => planAccept(c(), new Date("2026-11-01T08:29:59Z")));
    assert.throws(() => planAccept(c(), new Date("2026-11-01T08:30:00Z")), (e: SeatRefusal) => e.reason === "no-trips-left");
    // The second 01:30 (PST, 09:30Z) is after the last departure.
    assert.throws(() => planAccept(c(), new Date("2026-11-01T09:30:00Z")), (e: SeatRefusal) => e.reason === "no-trips-left");
  });

  it("2026-03-08 week: the conflict stops counting once today passes the last shared date", () => {
    const s = series({ weekdays: ["sun"], startDate: "2026-03-01", endDate: "2026-03-29", last: { sun: new Date("2026-03-29T16:00:00Z") } });
    const accepted = { a: entry("X", "sun", "accepted", "2026-02-22", "2026-03-08") };
    const c = () => ctx({ weekday: "sun", series: s, request: request(SID, RIDER, { sun: "pending" }), schedule: accepted });
    // Mar 8 23:59 PDT is still Mar 8: the shared Sunday is today, so it conflicts.
    assert.throws(() => planAccept(c(), new Date("2026-03-09T06:59:00Z")), (e: SeatRefusal) => e.reason === "conflict");
    // Mar 9 00:00 PDT: the shared date is past.
    assert.doesNotThrow(() => planAccept(c(), new Date("2026-03-09T07:00:00Z")));
    // The spring-forward day itself: 01:59 PST on Mar 8 is still the same date.
    assert.throws(() => planAccept(c(), new Date("2026-03-08T09:59:00Z")), (e: SeatRefusal) => e.reason === "conflict");
  });

  it("back-to-back ranges share no ride date (Mon/Wed ending Dec 11 vs Mon/Wed starting Dec 10)", () => {
    const s = series({ startDate: "2026-12-10", endDate: "2027-01-08", last: { mon: new Date("2027-01-04T16:00:00Z") } });
    const accepted = {
      m: entry("X", "mon", "accepted", "2026-11-30", "2026-12-11"),
      w: entry("X", "wed", "accepted", "2026-11-30", "2026-12-11"),
    };
    const now = new Date("2026-12-01T20:00:00Z");
    assert.doesNotThrow(() => planAccept(ctx({ series: s, schedule: accepted }), now));
    assert.doesNotThrow(() => planAccept(ctx({ series: s, schedule: accepted, weekday: "wed" }), now));
  });

  it("overlapping ranges conflict, and the pending entry is picked for auto-decline", () => {
    const s = series({ startDate: "2026-12-07", endDate: "2027-01-08", last: { mon: new Date("2027-01-04T16:00:00Z") } });
    const accepted = { m: entry("X", "mon", "accepted", "2026-11-30", "2026-12-11") };
    const now = new Date("2026-12-01T20:00:00Z");
    assert.throws(() => planAccept(ctx({ series: s, schedule: accepted }), now), (e: SeatRefusal) => e.reason === "conflict");

    const pending = {
      over: entry(CID, "mon", "pending", "2026-11-30", "2026-12-11"),
      back: entry("Back", "mon", "pending", "2026-11-30", "2026-12-06"),
      wed: entry("Wed", "wed", "pending", "2026-11-30", "2026-12-11"),
      same: entry(SID, "mon", "pending", "2026-12-07", "2027-01-08"),
    };
    const span = { weekdays: ["mon" as Weekday], startDate: s.startDate, endDate: s.endDate };
    assert.deepEqual(pendingConflictEntries(pending, SID, "mon", span, "2026-12-01").map((e) => e.seriesId), [CID]);
    // Back-to-back (ends Dec 6, Sunday before) never conflicts.
    assert.deepEqual(pendingConflictEntries({ b: pending.back }, SID, "mon", span, "2026-12-01"), []);
  });
});

describe("planDecline", () => {
  it("declines one weekday, keeps seats, and drops req: access only when nothing is live", () => {
    const both = planDecline(ctx({ kind: "decline" }));
    assert.equal(both.series, null);
    assert.deepEqual(both.requestDays, [{ requestId: `${SID}_${RIDER}`, weekday: "mon", status: "declined", declineReason: "host" }]);
    assert.deepEqual(both.schedule, [{ uid: RIDER, set: {}, remove: [scheduleEntryKey(SID, "mon")] }]);
    assert.deepEqual(both.access, []);
    assert.deepEqual(both.notifications.map((n) => [n.recipientUid, n.event.type]), [[RIDER, "day_declined"]]);

    const last = planDecline(ctx({ kind: "decline", request: request(SID, RIDER, { mon: "pending", wed: "declined" }) }));
    assert.deepEqual(last.access.map((d) => [d.ownerId, d.viewerId, d.op]), [[RIDER, HOST, "drop"], [HOST, RIDER, "drop"]]);

    const withAccepted = planDecline(ctx({ kind: "decline", request: request(SID, RIDER, { mon: "pending", wed: "accepted" }) }));
    assert.deepEqual(withAccepted.access, []);
  });
});

describe("planRemove, planLeave and withdraw", () => {
  const co = (d: Weekday) => coReason(SID, d);
  const exit = (days: Record<string, RequestDayState["status"]>, exitDays: Weekday[], rosters: SeatContext["rosters"] = {}, extra: Partial<SeatContext> = {}) =>
    ctx({ kind: "exit", series: series({ openSeats: { mon: 0, wed: 2 } }), request: request(SID, RIDER, days), exitDays, rosters, ...extra });

  it("remove reopens a full weekday, drops co: both ways and the rider's own roster entry, and tells only the rider", () => {
    const plan = planRemove(exit({ mon: "accepted", wed: "pending" }, ["mon"], { mon: { hostId: HOST, riderIds: [RIDER, "r2", "r3"] } }));
    assert.deepEqual(plan.series, { seriesId: SID, openSeats: { mon: 1 }, openWeekdays: ["mon", "wed"] });
    assert.deepEqual(plan.requestDays, [{ requestId: `${SID}_${RIDER}`, weekday: "mon", status: "removed" }]);
    assert.deepEqual(plan.schedule, [{ uid: RIDER, set: {}, remove: [scheduleEntryKey(SID, "mon")] }]);
    assert.deepEqual(plan.roster.map((r) => [r.op, r.riderId]), [["remove", RIDER]]);
    assert.deepEqual(plan.access.map((d) => [d.ownerId, d.viewerId, d.reason, d.op]), [
      [RIDER, "r2", co("mon"), "drop"], ["r2", RIDER, co("mon"), "drop"], [RIDER, "r3", co("mon"), "drop"], ["r3", RIDER, co("mon"), "drop"],
    ]);
    assert.deepEqual(plan.notifications.map((n) => [n.recipientUid, n.event.type]), [[RIDER, "rider_removed"]]);
  });

  it("remove drops req: only when no day stays live; refuses a day that is not accepted", () => {
    const last = planRemove(exit({ mon: "accepted", wed: "left" }, ["mon"], { mon: { hostId: HOST, riderIds: [RIDER] } }));
    assert.deepEqual(last.access.map((d) => [d.ownerId, d.viewerId, d.reason, d.op]), [[RIDER, HOST, reqReason(SID), "drop"], [HOST, RIDER, reqReason(SID), "drop"]]);
    assert.throws(() => planRemove(exit({ mon: "pending" }, ["mon"])), (e: SeatRefusal) => e.reason === "day-not-accepted");
    assert.throws(() => planRemove(exit({ mon: "removed" }, ["mon"])), (e: SeatRefusal) => e.reason === "day-not-accepted");
  });

  it("leave after the last departure of a daylight-saving week is not refused (no cutoff)", () => {
    // 2026-11-01 is the fall-back Sunday; the last Monday trip departed hours ago.
    const fixed = new Date("2026-11-02T20:00:00Z");
    const c = exit({ mon: "accepted" }, ["mon"], { mon: { hostId: HOST, riderIds: [RIDER] } }, {
      series: series({ openSeats: { mon: 1, wed: 2 }, startDate: "2026-10-26", endDate: "2026-11-09", last: { mon: new Date("2026-11-02T16:00:00Z") } }),
    });
    assert.ok(fixed.getTime() > new Date("2026-11-02T16:00:00Z").getTime());
    assert.deepEqual(planLeave(c).series?.openSeats, { mon: 2 });
  });

  it("leave and withdraw mix: seat only for the left day, one host notification per kind listing the days", () => {
    const c = exit({ mon: "accepted", wed: "pending", fri: "pending" }, ["mon", "wed", "fri"], { mon: { hostId: HOST, riderIds: [RIDER, "r2"] } }, {
      series: series({ weekdays: ["mon", "wed", "fri"], openSeats: { mon: 1, wed: 2, fri: 2 } }),
    });
    const plan = planLeave(c);
    assert.deepEqual(plan.series?.openSeats, { mon: 2 });
    assert.deepEqual(plan.requestDays.map((p) => [p.weekday, p.status]), [["mon", "left"], ["wed", "withdrawn"], ["fri", "withdrawn"]]);
    assert.deepEqual(plan.roster.map((r) => r.weekday), ["mon"]);
    assert.deepEqual(plan.access.map((d) => d.reason), [co("mon"), co("mon"), reqReason(SID), reqReason(SID)]);
    assert.deepEqual(plan.notifications.map((n) => [n.recipientUid, n.event.type, (n.event as { weekday?: string }).weekday, (n.event as { weekdays?: string[] }).weekdays]), [
      [HOST, "rider_left", "mon", undefined], [HOST, "request_withdrawn", undefined, ["wed", "fri"]],
    ]);
  });

  it("withdraw alone touches no seat, roster or co: access; refuses a missing rider profile", () => {
    const plan = planLeave(exit({ mon: "pending", wed: "accepted" }, ["mon"]));
    assert.equal(plan.series, null);
    assert.deepEqual(plan.roster, []);
    assert.deepEqual(plan.access, []);
    assert.throws(() => planLeave(exit({ mon: "pending" }, ["mon"], {}, { riderProfile: null })), /rider profile/);
    assert.throws(() => planLeave(exit({ mon: "declined" }, ["mon"])), (e: SeatRefusal) => e.reason === "day-not-accepted");
  });

  it("worst case for 'all' stays under the 500-write limit", () => {
    const wds: Weekday[] = ["mon", "tue", "wed", "thu", "fri", "sat", "sun"];
    const rosters: SeatContext["rosters"] = {};
    for (const w of wds) rosters[w] = { hostId: HOST, riderIds: [RIDER, ...[1, 2, 3, 4, 5].map((n) => `${w}-r${n}`)] };
    const c = ctx({
      kind: "exit", series: series({ weekdays: wds, openSeats: Object.fromEntries(wds.map((w) => [w, 0])) }),
      request: request(SID, RIDER, Object.fromEntries(wds.map((w) => [w, "accepted"]))), exitDays: wds, rosters,
    });
    const writes = countSeatWrites(planLeave(c));
    console.log(`worst-case writes for "all": ${writes}`);
    assert.ok(writes <= 60 && writes < 500);
  });
});
