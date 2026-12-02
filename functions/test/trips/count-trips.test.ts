// Trip counting tests (ADR 0017). Fixed data, no clock, no emulator.
import { describe, it } from "node:test";
import assert from "node:assert/strict";
import { countSeriesTrips } from "../../src/shared/trips/index.ts";
import type { RequestDayState, RequestDoc } from "../../src/shared/schema/request.ts";
import type { SeriesDoc } from "../../src/shared/schema/series.ts";
import type { Weekday } from "../../src/shared/schema/weekday.ts";

const SID = "SeriesAAAAAAAAAAAAAA";
const ts = (iso: string) => {
  const d = new Date(iso);
  return { seconds: Math.floor(d.getTime() / 1000), nanoseconds: 0, toDate: () => d };
};
const route = (totalMeters: number) => ({ legs: [], totalMeters, totalDurationSec: 0, times: [] });
const leg = (departTime: string, meters: number) => ({ departTime, campusPointId: "c", stops: [], route: route(meters) });

function series(over: Record<string, unknown> = {}, weekdays: Weekday[] = ["mon", "wed"], depart: Partial<Record<Weekday, string>> = {}): SeriesDoc {
  const days: Record<string, unknown> = {};
  for (const w of weekdays) days[w] = { toCampus: leg(depart[w] ?? "07:30", 1000), fromCampus: leg("16:00", 1500) };
  return { hostId: "host-1", status: "active", startDate: "2026-11-02", endDate: "2026-11-25", weekdays, days, ...over } as unknown as SeriesDoc;
}
type DaySpec = Partial<Record<"status" | "acceptedAt" | "leftAt" | "removedAt", string>>;
function req(riderId: string, days: Partial<Record<Weekday, DaySpec>>, seriesId = SID): RequestDoc {
  const out: Record<string, RequestDayState> = {};
  for (const [w, s] of Object.entries(days) as [Weekday, DaySpec][]) {
    out[w] = {
      status: (s.status ?? "accepted") as RequestDayState["status"],
      ...(s.acceptedAt ? { acceptedAt: ts(s.acceptedAt) } : {}),
      ...(s.leftAt ? { leftAt: ts(s.leftAt) } : {}),
      ...(s.removedAt ? { removedAt: ts(s.removedAt) } : {}),
    } as RequestDayState;
  }
  return { seriesId, riderId, hostId: "host-1", weekdays: Object.keys(out), days: out, createdAt: ts("2026-10-01T00:00:00Z") } as unknown as RequestDoc;
}
const ALLR = { from: "2026-11-01", to: "2026-11-30" };
const count = (s: SeriesDoc, requests: RequestDoc[], range = ALLR) => countSeriesTrips({ seriesId: SID, series: s, requests, range });
const dates = (r: ReturnType<typeof count>) => r.trips.map((t) => t.date);

// Base: Mon/Wed 07:30 PST. Mondays 11-02 (15:30Z), 11-09, 11-16, 11-23; Wednesdays 11-04, 11-11, 11-18, 11-25.
const ALL_DATES = ["2026-11-02", "2026-11-04", "2026-11-09", "2026-11-11", "2026-11-16", "2026-11-18", "2026-11-23", "2026-11-25"];
const EARLY = "2026-10-20T00:00:00Z";

describe("countSeriesTrips: acceptance", () => {
  it("accepted before the first departure counts every date", () => {
    const r = count(series(), [req("a", { mon: { acceptedAt: EARLY }, wed: { acceptedAt: EARLY } })]);
    assert.deepEqual(dates(r), ALL_DATES);
  });
  it("accepted after Monday's departure starts the next week", () => {
    const r = count(series(), [req("a", { mon: { acceptedAt: "2026-11-02T16:00:00Z" } })]);
    assert.deepEqual(dates(r), ["2026-11-09", "2026-11-16", "2026-11-23"]);
  });
  it("accepted exactly at the departure does not count that trip", () => {
    const r = count(series(), [req("a", { mon: { acceptedAt: "2026-11-02T15:30:00Z" } })]);
    assert.deepEqual(dates(r), ["2026-11-09", "2026-11-16", "2026-11-23"]);
    const before = count(series(), [req("a", { mon: { acceptedAt: "2026-11-02T15:29:59Z" } })]);
    assert.equal(before.trips[0]?.date, "2026-11-02");
  });
  it("no acceptedAt never counts, whatever the status", () => {
    assert.deepEqual(dates(count(series(), [req("a", { mon: { status: "accepted" } })])), []);
  });
});

describe("countSeriesTrips: leave and remove", () => {
  for (const field of ["leftAt", "removedAt"] as const) {
    it(`${field} before, after and exactly at the departure`, () => {
      const at = (iso: string) => dates(count(series(), [req("a", { mon: { acceptedAt: EARLY, [field]: iso } })]));
      // Left before Monday 11-09's departure (15:30Z) but after 11-02's: only 11-02 counts.
      assert.deepEqual(at("2026-11-05T00:00:00Z"), ["2026-11-02"]);
      // Before the very first departure: nothing.
      assert.deepEqual(at("2026-11-02T15:29:00Z"), []);
      // Exactly at the first departure: that trip still counts, later ones do not.
      assert.deepEqual(at("2026-11-02T15:30:00Z"), ["2026-11-02"]);
      // After the first departure: counts it.
      assert.deepEqual(at("2026-11-02T15:31:00Z"), ["2026-11-02"]);
    });
  }
});

describe("countSeriesTrips: series cancel", () => {
  it("cancelled mid-week: Monday counts, Wednesday and later do not", () => {
    const s = series({ status: "cancelled", cancelledAt: ts("2026-11-17T20:00:00Z") });
    const r = count(s, [req("a", { mon: { acceptedAt: EARLY }, wed: { acceptedAt: EARLY } })]);
    assert.deepEqual(dates(r), ALL_DATES.slice(0, 5)); // through Monday 11-16
  });
  it("cancelled exactly at the departure still counts that trip", () => {
    const s = series({ cancelledAt: ts("2026-11-04T15:30:00Z") });
    const r = count(s, [req("a", { wed: { acceptedAt: EARLY } })]);
    assert.deepEqual(dates(r), ["2026-11-04"]);
  });
});

describe("countSeriesTrips: end date", () => {
  it("counts the last date and nothing after, ignoring endedAt", () => {
    const s = series({ status: "ended", endedAt: ts("2026-12-30T00:00:00Z") });
    const r = count(s, [req("a", { wed: { acceptedAt: EARLY } })], { from: "2026-11-01", to: "2026-12-31" });
    assert.equal(r.trips.at(-1)?.date, "2026-11-25");
    assert.equal(r.trips.length, 4);
  });
  it("a weekday still accepted after the series ended stops at the end date", () => {
    const s = series({ endDate: "2026-11-11" });
    const r = count(s, [req("a", { mon: { acceptedAt: EARLY } })]);
    assert.deepEqual(dates(r), ["2026-11-02", "2026-11-09"]);
  });
});

describe("countSeriesTrips: range", () => {
  it("excludes dates before startDate and outside [from, to]", () => {
    const r = count(series(), [req("a", { mon: { acceptedAt: EARLY }, wed: { acceptedAt: EARLY } })], { from: "2026-10-01", to: "2026-11-10" });
    assert.deepEqual(dates(r), ["2026-11-02", "2026-11-04", "2026-11-09"]);
    const r2 = count(series(), [req("a", { mon: { acceptedAt: EARLY }, wed: { acceptedAt: EARLY } })], { from: "2026-11-04", to: "2026-11-09" });
    assert.deepEqual(dates(r2), ["2026-11-04", "2026-11-09"]);
  });
  it("a range with no dates in the series gives zero trips", () => {
    const rq = [req("a", { mon: { acceptedAt: EARLY } })];
    assert.deepEqual(count(series(), rq, { from: "2026-12-01", to: "2026-12-31" }).trips, []);
    assert.deepEqual(count(series(), rq, { from: "2026-10-01", to: "2026-10-31" }).trips, []);
    assert.deepEqual(count(series(), rq, { from: "2026-11-05", to: "2026-11-06" }).trips, []);
  });
});

describe("countSeriesTrips: host trips and statuses", () => {
  it("lists a date with one counted rider and omits a date where every rider fails", () => {
    const a = req("a", { mon: { acceptedAt: "2026-11-02T16:00:00Z" } }); // starts 11-09
    const b = req("b", { mon: { acceptedAt: EARLY, removedAt: "2026-11-05T00:00:00Z" } }); // only 11-02
    const r = count(series(), [a, b]);
    assert.deepEqual(r.trips.map((t) => [t.date, t.riderIds]), [
      ["2026-11-02", ["b"]],
      ["2026-11-09", ["a"]],
      ["2026-11-16", ["a"]],
      ["2026-11-23", ["a"]],
    ]);
  });
  it("several riders, including all leaving after the departure, are still listed", () => {
    const rq = ["b", "a", "c"].map((id) => req(id, { mon: { acceptedAt: EARLY, leftAt: "2026-11-02T20:00:00Z" } }));
    const r = count(series(), rq);
    assert.deepEqual(r.trips.map((t) => t.riderIds), [["a", "b", "c"]]);
  });
  it("pending, declined and withdrawn never count (no acceptedAt)", () => {
    const rq = (["pending", "declined", "withdrawn"] as const).map((status, i) => req(`r${i}`, { mon: { status } }));
    assert.deepEqual(count(series(), rq).trips, []);
  });
  it("status is ignored: timestamps alone decide", () => {
    const r = count(series(), [req("a", { mon: { status: "left", acceptedAt: EARLY, leftAt: "2026-11-02T20:00:00Z" } })]);
    assert.deepEqual(dates(r), ["2026-11-02"]);
  });
  it("leaving Monday does not affect Wednesday", () => {
    const r = count(series(), [req("a", { mon: { acceptedAt: EARLY, leftAt: EARLY }, wed: { acceptedAt: EARLY } })]);
    assert.deepEqual(dates(r), ["2026-11-04", "2026-11-11", "2026-11-18", "2026-11-25"]);
  });
  it("accepted then left on a later week counts only the earlier weeks", () => {
    const r = count(series(), [req("a", { mon: { acceptedAt: EARLY, leftAt: "2026-11-12T00:00:00Z" } })]);
    assert.deepEqual(dates(r), ["2026-11-02", "2026-11-09"]);
  });
});

describe("countSeriesTrips: week boundaries", () => {
  const sat = series({ startDate: "2026-11-02", endDate: "2026-11-15" }, ["sat", "sun"]);
  const rq = [req("a", { sat: { acceptedAt: EARLY }, sun: { acceptedAt: EARLY } })];
  it("Sunday's weekStart is the previous Monday", () => {
    const r = count(sat, rq);
    assert.deepEqual(r.trips.map((t) => [t.date, t.weekday, t.weekStart]), [
      ["2026-11-07", "sat", "2026-11-02"],
      ["2026-11-08", "sun", "2026-11-02"],
      ["2026-11-14", "sat", "2026-11-09"],
      ["2026-11-15", "sun", "2026-11-09"],
    ]);
  });
  it("a range starting mid-week clips the week", () => {
    const r = count(sat, rq, { from: "2026-11-08", to: "2026-11-14" });
    assert.deepEqual(r.trips.map((t) => [t.date, t.weekStart]), [["2026-11-08", "2026-11-02"], ["2026-11-14", "2026-11-09"]]);
  });
});

describe("countSeriesTrips: daylight saving", () => {
  it("spring forward 2026-03-08: 02:30 is 10:30Z; Monday 07:30 PDT is 14:30Z", () => {
    const s = series({ startDate: "2026-03-02", endDate: "2026-03-10" }, ["sun", "mon"], { sun: "02:30" });
    const range = { from: "2026-03-01", to: "2026-03-31" };
    const sun = (acceptedAt: string) => dates(count(s, [req("a", { sun: { acceptedAt } })], range));
    assert.deepEqual(sun("2026-03-08T10:15:00Z"), ["2026-03-08"]);
    assert.deepEqual(sun("2026-03-08T10:30:00Z"), []);
    const r = count(s, [req("a", { sun: { acceptedAt: "2026-02-01T00:00:00Z" }, mon: { acceptedAt: "2026-03-09T15:00:00Z" } })], range);
    assert.equal(r.trips.find((t) => t.date === "2026-03-08")?.departureAt.toISOString(), "2026-03-08T10:30:00.000Z");
    assert.equal(r.trips.find((t) => t.date === "2026-03-08")?.weekStart, "2026-03-02");
    assert.ok(!dates(r).includes("2026-03-09")); // accepted 15:00Z, after 14:30Z
    const ok = count(s, [req("a", { mon: { acceptedAt: "2026-03-09T14:29:00Z" } })], range);
    assert.ok(dates(ok).includes("2026-03-09"));
  });
  it("fall back 2026-11-01: 01:30 is 08:30Z; Monday 07:30 PST is 15:30Z", () => {
    const s = series({ startDate: "2026-11-01", endDate: "2026-11-02" }, ["sun", "mon"], { sun: "01:30" });
    const r = count(s, [req("a", { sun: { acceptedAt: EARLY, leftAt: "2026-11-01T09:00:00Z" }, mon: { acceptedAt: "2026-11-02T15:00:00Z" } })]);
    assert.deepEqual(r.trips.map((t) => [t.date, t.departureAt.toISOString()]), [
      ["2026-11-01", "2026-11-01T08:30:00.000Z"],
      ["2026-11-02", "2026-11-02T15:30:00.000Z"],
    ]);
  });
});

describe("countSeriesTrips: errors", () => {
  const rq = [req("a", { mon: { acceptedAt: EARLY } })];
  it("rejects from after to", () => {
    assert.throws(() => count(series(), rq, { from: "2026-11-10", to: "2026-11-09" }));
  });
  it("rejects an invalid date", () => {
    assert.throws(() => count(series(), rq, { from: "2026-13-01", to: "2026-11-09" }));
  });
  it("rejects a request for another series", () => {
    assert.throws(() => count(series(), [req("a", {}, "OtherSeriesBBBBBBBBBB")]));
  });
  it("rejects a repeated rider", () => {
    assert.throws(() => count(series(), [req("a", {}), req("a", {})]));
  });
  it("rejects a selected weekday without a schedule", () => {
    const s = series();
    delete (s.days as Record<string, unknown>)["wed"];
    assert.throws(() => count(s, rq));
  });
});

describe("countSeriesTrips: output", () => {
  it("is sorted by date, riderIds sorted, roundTripMeters is both legs, host and series ids echo", () => {
    const r = count(series(), [req("zed", { wed: { acceptedAt: EARLY }, mon: { acceptedAt: EARLY } }), req("amy", { mon: { acceptedAt: EARLY } })]);
    assert.equal(r.seriesId, SID);
    assert.equal(r.hostId, "host-1");
    const d = dates(r);
    assert.deepEqual(d, [...d].sort());
    assert.deepEqual(r.trips[0]?.riderIds, ["amy", "zed"]);
    assert.equal(r.trips[0]?.roundTripMeters, 2500);
    assert.equal(r.trips[0]?.weekday, "mon");
    assert.equal(r.trips[0]?.weekStart, "2026-11-02");
    assert.equal(r.trips[1]?.weekStart, "2026-11-02"); // Wednesday 11-04
  });
});
