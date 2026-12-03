// Trip counting (ADR 0017, contract #29; rule: docs/data-model.md §2.12). Pure: records in,
// counted trips out. No Firestore, no clock. The export (#32) loads the records and passes them in.

import type { RequestDoc } from "../schema/request.ts";
import type { SeriesDoc } from "../schema/series.ts";
import type { PacificDate, TimestampLike } from "../schema/types.ts";
import type { Weekday } from "../schema/weekday.ts";
import { addDays, pacificInstant, weekdayOf } from "../time/pacific.ts";

/** Inclusive Pacific date range. */
export interface TripRange {
  from: PacificDate;
  to: PacificDate;
}

export interface CountTripsInput {
  seriesId: string;
  series: SeriesDoc;
  /** Every request of this series, any status. Throws if a seriesId differs or a riderId repeats. */
  requests: readonly RequestDoc[];
  range: TripRange;
}

export interface CountedTrip {
  date: PacificDate;
  weekday: Weekday;
  /** Monday of the date's Monday-to-Sunday week. */
  weekStart: PacificDate;
  /** The `toCampus` departure instant. */
  departureAt: Date;
  /** Riders whose weekday counts, sorted, at least one. */
  riderIds: string[];
  /** `toCampus.route.totalMeters` plus `fromCampus.route.totalMeters`. */
  roundTripMeters: number;
}

export interface SeriesTrips {
  seriesId: string;
  hostId: string;
  /** Ascending by date. A date with no counted rider is absent. */
  trips: CountedTrip[];
}

const ms = (ts?: TimestampLike): number | undefined => (ts === undefined ? undefined : ts.toDate().getTime());

/** Mondays-first offset: 0 for Monday ... 6 for Sunday. */
const OFFSET: Record<Weekday, number> = { mon: 0, tue: 1, wed: 2, thu: 3, fri: 4, sat: 5, sun: 6 };

/**
 * Every date that can hold a trip: in the series' dates and the range, on a selected weekday,
 * ascending. The one place dates are enumerated: the seam where a future no-class-days filter
 * would go (not built).
 */
function candidateDates(series: SeriesDoc, range: TripRange): PacificDate[] {
  const from = series.startDate > range.from ? series.startDate : range.from;
  const to = series.endDate < range.to ? series.endDate : range.to;
  const out: PacificDate[] = [];
  for (let d = from; d <= to; d = addDays(d, 1)) {
    if (series.weekdays.includes(weekdayOf(d))) out.push(d);
  }
  return out;
}

export function countSeriesTrips(input: CountTripsInput): SeriesTrips {
  const { seriesId, series, requests, range } = input;
  weekdayOf(range.from); // throws on an invalid date
  weekdayOf(range.to);
  if (range.from > range.to) throw new Error(`range starts after it ends: ${range.from} > ${range.to}`);
  const seen = new Set<string>();
  for (const r of requests) {
    if (r.seriesId !== seriesId) throw new Error(`request for series ${r.seriesId}, expected ${seriesId}`);
    if (seen.has(r.riderId)) throw new Error(`rider ${r.riderId} appears twice`);
    seen.add(r.riderId);
  }
  const cancelledAt = ms(series.cancelledAt);
  const riders = [...requests].sort((a, b) => (a.riderId < b.riderId ? -1 : a.riderId > b.riderId ? 1 : 0));

  const trips: CountedTrip[] = [];
  for (const date of candidateDates(series, range)) {
    const weekday = weekdayOf(date);
    const day = series.days[weekday];
    if (day === undefined) throw new Error(`no schedule for ${weekday}`);
    const departureAt = pacificInstant(date, day.toCampus.departTime);
    const d = departureAt.getTime();
    if (cancelledAt !== undefined && cancelledAt < d) continue;
    const riderIds: string[] = [];
    for (const r of riders) {
      const s = r.days[weekday];
      const acceptedAt = ms(s?.acceptedAt);
      if (s === undefined || acceptedAt === undefined || !(acceptedAt < d)) continue;
      const leftAt = ms(s.leftAt);
      const removedAt = ms(s.removedAt);
      if (leftAt !== undefined && leftAt < d) continue;
      if (removedAt !== undefined && removedAt < d) continue;
      riderIds.push(r.riderId);
    }
    if (riderIds.length === 0) continue;
    trips.push({
      date,
      weekday,
      weekStart: addDays(date, -OFFSET[weekday]),
      departureAt,
      riderIds,
      roundTripMeters: day.toCampus.route.totalMeters + day.fromCampus.route.totalMeters,
    });
  }
  return { seriesId, hostId: series.hostId, trips };
}
