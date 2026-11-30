// Pure planner tests for the close step (ADR 0015). Fixed data, no emulator.
import { describe, it } from "node:test";
import assert from "node:assert/strict";
import {
  countSeatWrites,
  planCloseAtomic,
  planCloseChunk,
  planCloseSeries,
  type CloseContext,
  type SeatRequestRef,
} from "../../src/shared/seats/index.ts";
import { coReason, reqReason, scheduleEntryKey } from "../../src/shared/schema/keys.ts";
import type { RequestDoc } from "../../src/shared/schema/request.ts";
import type { SeriesDoc } from "../../src/shared/schema/series.ts";
import type { Weekday } from "../../src/shared/schema/weekday.ts";

const SID = "SeriesAAAAAAAAAAAAAA";
const HOST = "host-1";
const ALL: Weekday[] = ["mon", "tue", "wed", "thu", "fri", "sat", "sun"];
const ts = (d: Date) => ({ seconds: Math.floor(d.getTime() / 1000), nanoseconds: 0, toDate: () => d });
const NOW = new Date("2026-11-23T20:00:00Z"); // Monday 12:00 PST

function series(status: SeriesDoc["status"] = "active", weekdays: Weekday[] = ["mon", "wed"]): SeriesDoc {
  return {
    hostId: HOST, status, pickupSpot: { text: "1 Pickup Way", placeId: "p", lat: 1, lng: 2 },
    startDate: "2026-11-16", endDate: "2026-12-18", priceDollars: 5, vehicle: "Car", maxRiders: 6,
    weekdays, days: {}, openSeats: Object.fromEntries(weekdays.map((w) => [w, 6])), openWeekdays: weekdays, lastDepartureAt: {},
    inputHash: "h", postedAt: ts(NOW),
  } as unknown as SeriesDoc;
}
function req(riderId: string, days: Record<string, string>): SeatRequestRef {
  return {
    requestId: `${SID}_${riderId}`,
    request: {
      seriesId: SID, riderId, hostId: HOST, weekdays: Object.keys(days) as Weekday[],
      days: Object.fromEntries(Object.entries(days).map(([k, v]) => [k, { status: v }])), createdAt: ts(NOW),
    } as unknown as RequestDoc,
  };
}
function ctx(requests: SeatRequestRef[], rosters: CloseContext["rosters"] = {}, s = series()): CloseContext {
  return { seriesId: SID, series: s, hostProfile: { firstName: "Hosty", lastName: "Person" } as never, requests, rosters };
}
const roster = (...riderIds: string[]) => ({ hostId: HOST, riderIds }) as never;
const dropped = (plan: ReturnType<typeof planCloseSeries>, owner: string, viewer: string, reason: string) =>
  plan.access.some((d) => d.ownerId === owner && d.viewerId === viewer && d.reason === reason && d.op === "drop");

describe("planCloseSeries", () => {
  it("declines pending days with the kind's reason and keeps accepted days", () => {
    for (const [kind, reason] of [["cancel", "series-cancelled"], ["end", "series-ended"]] as const) {
      const p = planCloseSeries(ctx([req("a", { mon: "pending", wed: "accepted" }), req("b", { mon: "left", wed: "declined" })]), kind);
      assert.deepEqual(p.requestDays, [{ requestId: `${SID}_a`, weekday: "mon", status: "declined", declineReason: reason }]);
      assert.deepEqual(p.series, { seriesId: SID, openSeats: {}, openWeekdays: [], close: kind });
      assert.deepEqual(p.roster, [], "rosters are untouched");
    }
  });

  it("drops req: both ways for every request, even one with an accepted day, and the host's hosted series", () => {
    const p = planCloseSeries(ctx([req("a", { mon: "accepted" }), req("b", { mon: "pending" }), req("c", { mon: "withdrawn" })]), "cancel");
    for (const r of ["a", "b", "c"]) {
      assert.ok(dropped(p, r, HOST, reqReason(SID)));
      assert.ok(dropped(p, HOST, r, reqReason(SID)));
    }
    assert.deepEqual(p.hostedDrops, [{ hostId: HOST, seriesId: SID }]);
    assert.ok(p.access.every((d) => d.op === "drop"));
  });

  it("drops co: for every pair on every roster, both ways, and nothing else", () => {
    const p = planCloseSeries(ctx([], { mon: roster("a", "b", "c"), wed: roster("a", "b") }), "end");
    for (const [x, y] of [["a", "b"], ["a", "c"], ["b", "c"]]) {
      assert.ok(dropped(p, x!, y!, coReason(SID, "mon")) && dropped(p, y!, x!, coReason(SID, "mon")));
    }
    assert.ok(dropped(p, "a", "b", coReason(SID, "wed")));
    assert.equal(p.access.length, 6 + 2);
    assert.ok(p.access.every((d) => d.reason.startsWith("co:")), "no other reason is touched, so another series keeps its access");
  });

  it("removes the host's hosting entries and each live rider's entries; notifies by kind", () => {
    const requests = [req("a", { mon: "pending", wed: "accepted" }), req("b", { mon: "accepted" }), req("c", { mon: "declined" })];
    const cancel = planCloseSeries(ctx(requests), "cancel");
    assert.deepEqual(cancel.schedule.find((s) => s.uid === HOST)?.remove, [scheduleEntryKey(SID, "mon"), scheduleEntryKey(SID, "wed")]);
    assert.deepEqual(cancel.schedule.find((s) => s.uid === "a")?.remove, [scheduleEntryKey(SID, "mon"), scheduleEntryKey(SID, "wed")]);
    assert.equal(cancel.schedule.find((s) => s.uid === "c"), undefined, "a rider with nothing live is left alone");
    assert.deepEqual(cancel.notifications.map((n) => [n.recipientUid, n.event.type]), [["a", "series_cancelled"], ["b", "series_cancelled"]]);
    const end = planCloseSeries(ctx(requests), "end");
    assert.deepEqual(end.notifications.map((n) => [n.recipientUid, n.event.type]), [[HOST, "series_ended"], ["a", "series_ended"], ["b", "series_ended"]]);
    assert.deepEqual(end.notifications.map((n) => (n.event as { audience: string }).audience), ["host", "rider", "rider"]);
  });

  it("tells a pending-only rider too", () => {
    const p = planCloseSeries(ctx([req("a", { mon: "pending" })]), "cancel");
    assert.deepEqual(p.notifications.map((n) => n.recipientUid), ["a"]);
  });

  it("is a no-op for a series that is already closed", () => {
    for (const status of ["cancelled", "ended"] as const) {
      const p = planCloseSeries(ctx([req("a", { mon: "pending" })], { mon: roster("a", "b") }, series(status)), "cancel");
      assert.equal(countSeatWrites(p), 0);
      assert.equal(p.series, null);
      assert.equal(planCloseAtomic(ctx([req("a", { mon: "pending" })], {}, series(status)), "end").series, null);
    }
  });

  it("measures writes at the staging threshold: 42 accepted riders plus pending riders", () => {
    const build = (pending: number) => {
      const requests: SeatRequestRef[] = [];
      const rosters: CloseContext["rosters"] = {};
      ALL.forEach((wd, w) => {
        const ids: string[] = [];
        for (let i = 0; i < 6; i++) { ids.push(`acc-${w}-${i}`); requests.push(req(`acc-${w}-${i}`, { [wd]: "accepted" })); }
        rosters[wd] = roster(...ids);
      });
      for (let i = 0; i < pending; i++) requests.push(req(`pend-${i}`, { mon: "pending" }));
      return ctx(requests, rosters, series("active", ALL));
    };
    // series 1 + request patches + (host + live riders) schedules + (host + all riders) access docs + notifications.
    const at = (n: number, kind: "cancel" | "end") => countSeatWrites(planCloseSeries(build(n), kind));
    assert.equal(at(92, "cancel"), 497);
    assert.equal(at(93, "cancel"), 501);
    assert.equal(at(92, "end"), 498);
    assert.equal(at(93, "end"), 502);
    assert.equal(at(82, "cancel"), 457);
    // Transaction 1 of a staged close stays far under the limit: series + one access doc per person.
    assert.equal(countSeatWrites(planCloseAtomic(build(200), "end")), 1 + 42 + 200 + 1);
  });
});

describe("planCloseChunk", () => {
  const base = (over: Partial<Parameters<typeof planCloseChunk>[0]> = {}) => ({
    seriesId: SID, series: series("cancelled"), hostProfile: { firstName: "H", lastName: "P" } as never, includeHost: false,
    requests: [req("a", { mon: "pending", wed: "accepted" })], schedules: {}, notified: new Set<string>(), ...over,
  });
  it("plans only what is still missing", () => {
    const fresh = planCloseChunk(base({ schedules: { a: { [scheduleEntryKey(SID, "mon")]: {} as never, [scheduleEntryKey(SID, "wed")]: {} as never } } }), "cancel");
    assert.equal(fresh.requestDays.length, 1);
    assert.deepEqual(fresh.schedule[0]?.remove.length, 2);
    assert.equal(fresh.notifications.length, 1);
    const done = planCloseChunk(base({ requests: [req("a", { mon: "declined", wed: "accepted" })], notified: new Set(["a"]) }), "cancel");
    assert.equal(countSeatWrites(done), 0);
    assert.equal(done.series, null);
  });
  it("end: includes the host's notice once", () => {
    assert.deepEqual(planCloseChunk(base({ includeHost: true, requests: [] }), "end").notifications.map((n) => n.recipientUid), [HOST]);
    assert.equal(planCloseChunk(base({ includeHost: true, requests: [], notified: new Set([HOST]) }), "end").notifications.length, 0);
    assert.equal(planCloseChunk(base({ includeHost: true, requests: [] }), "cancel").notifications.length, 0);
  });
});
