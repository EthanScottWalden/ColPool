// Pure part of the seat path (ADR 0013): the plan types, the conflict helpers and the planners.
// Nothing here reads, writes or touches the clock; `now` is passed in. `applySeatPlan` (apply.ts)
// is the only code that writes.

import { coReason, reqReason, scheduleEntryKey } from "../schema/keys.ts";
import type { DeclineReason, RequestDoc } from "../schema/request.ts";
import type { SeriesDoc } from "../schema/series.ts";
import type { PacificDate, ProfileDoc, RosterDoc, ScheduleEntry } from "../schema/types.ts";
import type { Weekday } from "../schema/weekday.ts";
import { hasTripsLeft, pacificDateOf } from "../time/pacific.ts";
import { conflictingWeekdays, type WeekdaySpan } from "../validation/conflicts.ts";
import { symmetricDeltas, type AccessDelta } from "../access/index.ts";
import type { NotificationEvent } from "../notifications/types.ts";

export type SeatKind = "accept" | "decline" | "release";

/** A refusal the caller maps to an error. `reason` strings are PROVISIONAL (ADR 0013). */
export type SeatRefusalReason = "not-found" | "full" | "no-trips-left" | "conflict" | "day-not-accepted";

export class SeatRefusal extends Error {
  readonly reason: SeatRefusalReason;
  constructor(reason: SeatRefusalReason) {
    super(`seat change refused: ${reason}`);
    this.name = "SeatRefusal";
    this.reason = reason;
  }
}

/** Data the seat path needs was missing (a profile). A server fault, not the caller's. */
export class SeatDataError extends Error {
  constructor(what: string) {
    super(`seat data missing: ${what}`);
    this.name = "SeatDataError";
  }
}

/** The plan would write more than one transaction may (Firestore limit 500). */
export class SeatWriteLimitError extends Error {
  readonly writes: number;
  constructor(writes: number) {
    super(`seat plan needs ${writes} writes`);
    this.name = "SeatWriteLimitError";
    this.writes = writes;
  }
}

export const MAX_TX_WRITES = 500;

/** A request some other rider or series may be touched through. */
export interface SeatRequestRef {
  requestId: string;
  request: RequestDoc;
}

/** The rider's pending weekday in another series that an accept auto-declines (RC-32). */
export interface ConflictTarget extends SeatRequestRef {
  series: SeriesDoc;
  hostProfile: ProfileDoc;
}

/** Everything read for one seat change. Built by `loadSeatContext`. */
export interface SeatContext {
  kind: SeatKind;
  requestId: string;
  weekday: Weekday;
  seriesId: string;
  request: RequestDoc;
  series: SeriesDoc;
  /** The rider's schedule entries (empty when the doc is missing). */
  schedule: Record<string, ScheduleEntry>;
  /** The host's profile, for notification text. */
  hostProfile: ProfileDoc;
  /** This weekday's roster as read in the same transaction (accept and release). */
  roster: RosterDoc | null;
  /** Other pending requests on this weekday; read only when an accept takes the last seat. */
  fullCandidates: SeatRequestRef[];
  /** The rider's pending weekdays in other series that conflict; read only on accept. */
  conflictTargets: ConflictTarget[];
}

export interface RequestDayPatch {
  requestId: string;
  weekday: Weekday;
  /** The applier adds the server timestamp that matches (acceptedAt, declinedAt, leftAt). */
  status: "accepted" | "declined" | "left";
  declineReason?: DeclineReason;
}

export interface SeatPlan {
  /** New seat count and open weekdays for one weekday of the series. */
  series: { seriesId: string; weekday: Weekday; openSeats: number; openWeekdays: Weekday[] } | null;
  requestDays: RequestDayPatch[];
  schedule: { uid: string; set: Record<string, ScheduleEntry>; remove: string[] }[];
  roster: { op: "add" | "remove"; seriesId: string; weekday: Weekday; hostId: string; riderId: string; current: RosterDoc | null }[];
  access: AccessDelta[];
  /** Always to the rider whose day was decided, never to the host (US-15). */
  notifications: { recipientUid: string; event: NotificationEvent }[];
}

// ---------- conflict helpers (RC-32; the one loop sendRequest and accept share) ----------

/** Weekdays of `span` that share a ride date, today or later, with an accepted or hosted entry. */
export function scheduleConflicts(
  entries: Record<string, ScheduleEntry> | undefined,
  span: WeekdaySpan,
  today: PacificDate,
): Set<Weekday> {
  const out = new Set<Weekday>();
  for (const e of Object.values(entries ?? {})) {
    if (e.state !== "accepted" && e.state !== "hosting") continue;
    for (const wd of conflictingWeekdays(span, { weekdays: [e.weekday], startDate: e.startDate, endDate: e.endDate }, today)) out.add(wd);
  }
  return out;
}

/** The rider's pending entries on `weekday` in other series that conflict with `span` (accept's auto-decline). */
export function pendingConflictEntries(
  entries: Record<string, ScheduleEntry> | undefined,
  seriesId: string,
  weekday: Weekday,
  span: WeekdaySpan,
  today: PacificDate,
): ScheduleEntry[] {
  return Object.values(entries ?? {}).filter(
    (e) =>
      e.state === "pending" &&
      e.seriesId !== seriesId &&
      e.weekday === weekday &&
      conflictingWeekdays(span, { weekdays: [e.weekday], startDate: e.startDate, endDate: e.endDate }, today).length > 0,
  );
}

// ---------- plan builder ----------

class Builder {
  readonly plan: SeatPlan = { series: null, requestDays: [], schedule: [], roster: [], access: [], notifications: [] };
  private readonly patches = new Map<string, RequestDayPatch[]>();

  patch(p: RequestDayPatch): void {
    this.plan.requestDays.push(p);
    this.patches.set(p.requestId, [...(this.patches.get(p.requestId) ?? []), p]);
  }

  scheduleFor(uid: string): SeatPlan["schedule"][number] {
    let s = this.plan.schedule.find((x) => x.uid === uid);
    if (!s) this.plan.schedule.push((s = { uid, set: {}, remove: [] }));
    return s;
  }

  /** Drops the host/rider `req:` access when the request ends with no day pending or accepted. */
  dropReqIfDone(ref: SeatRequestRef): void {
    const days = { ...ref.request.days };
    for (const p of this.patches.get(ref.requestId) ?? []) days[p.weekday] = { status: p.status };
    const live = Object.values(days).some((d) => d?.status === "pending" || d?.status === "accepted");
    if (!live) this.plan.access.push(...symmetricDeltas(ref.request.riderId, ref.request.hostId, reqReason(ref.request.seriesId), "drop"));
  }
}

function display(host: ProfileDoc, series: SeriesDoc) {
  return { hostName: { firstName: host.firstName, lastName: host.lastName }, pickupSpotName: series.pickupSpot.text };
}

function openWeekdaysAfter(series: SeriesDoc, weekday: Weekday, seats: number): Weekday[] {
  return series.weekdays.filter((w) => (w === weekday ? seats : (series.openSeats?.[w] ?? 0)) > 0);
}

function lastDeparture(series: SeriesDoc, wd: Weekday): Date | null {
  const last = series.lastDepartureAt?.[wd];
  return last && typeof last.toDate === "function" ? last.toDate() : null;
}

// ---------- planners ----------

/** Accept one pending weekday. Throws `SeatRefusal` (full, no-trips-left, conflict). */
export function planAccept(ctx: SeatContext, now: Date): SeatPlan {
  const { series, seriesId, weekday: wd, request } = ctx;
  const riderId = request.riderId;
  const hostId = series.hostId;
  const today = pacificDateOf(now);
  const seats = series.openSeats?.[wd] ?? 0;

  if (!(seats > 0)) throw new SeatRefusal("full");
  if (!hasTripsLeft(lastDeparture(series, wd), now)) throw new SeatRefusal("no-trips-left");
  const span: WeekdaySpan = { weekdays: [wd], startDate: series.startDate, endDate: series.endDate };
  if (scheduleConflicts(ctx.schedule, span, today).has(wd)) throw new SeatRefusal("conflict");

  const b = new Builder();
  const shown = display(ctx.hostProfile, series);
  const left = seats - 1;
  b.plan.series = { seriesId, weekday: wd, openSeats: left, openWeekdays: openWeekdaysAfter(series, wd, left) };

  b.patch({ requestId: ctx.requestId, weekday: wd, status: "accepted" });
  const mine = b.scheduleFor(riderId);
  mine.set[scheduleEntryKey(seriesId, wd)] = {
    seriesId, weekday: wd, role: "rider", state: "accepted", startDate: series.startDate, endDate: series.endDate,
  };
  b.plan.roster.push({ op: "add", seriesId, weekday: wd, hostId, riderId, current: ctx.roster });
  // Owner decision 2026-11-29: co: access both ways with every rider already on this weekday.
  for (const other of ctx.roster?.riderIds ?? []) {
    if (other !== riderId) b.plan.access.push(...symmetricDeltas(riderId, other, coReason(seriesId, wd), "add"));
  }
  b.plan.notifications.push({ recipientUid: riderId, event: { type: "day_accepted", seriesId, series: shown, weekday: wd } });

  // The weekday just filled: decline it in every other pending request (RC-15).
  if (seats === 1) {
    for (const other of ctx.fullCandidates) {
      if (other.requestId === ctx.requestId) continue;
      b.patch({ requestId: other.requestId, weekday: wd, status: "declined", declineReason: "full" });
      b.scheduleFor(other.request.riderId).remove.push(scheduleEntryKey(seriesId, wd));
      b.dropReqIfDone(other);
      b.plan.notifications.push({
        recipientUid: other.request.riderId,
        event: { type: "day_auto_declined_full", seriesId, series: shown, weekday: wd },
      });
    }
  }

  // The rider's conflicting pending weekdays in other series are declined (RC-32).
  for (const c of ctx.conflictTargets) {
    b.patch({ requestId: c.requestId, weekday: wd, status: "declined", declineReason: "conflict" });
    mine.remove.push(scheduleEntryKey(c.request.seriesId, wd));
    b.dropReqIfDone(c);
    b.plan.notifications.push({
      recipientUid: c.request.riderId,
      event: { type: "day_auto_declined_conflict", seriesId: c.request.seriesId, series: display(c.hostProfile, c.series), weekday: wd },
    });
  }
  return b.plan;
}

/** Decline one pending weekday by hand. No seat changes. */
export function planDecline(ctx: SeatContext): SeatPlan {
  const { series, seriesId, weekday: wd, request } = ctx;
  const b = new Builder();
  b.patch({ requestId: ctx.requestId, weekday: wd, status: "declined", declineReason: "host" });
  b.scheduleFor(request.riderId).remove.push(scheduleEntryKey(seriesId, wd));
  b.dropReqIfDone({ requestId: ctx.requestId, request });
  b.plan.notifications.push({
    recipientUid: request.riderId,
    event: { type: "day_declined", seriesId, series: display(ctx.hostProfile, series), weekday: wd },
  });
  return b.plan;
}

/**
 * A rider leaves an accepted weekday. Minimal: it exists in #40 so the accept-vs-leave race can be
 * tested. It frees the seat, marks the day `left` and removes the roster entry and schedule entry.
 * Notifications and the `co:` / `req:` access drops belong to #42 and #44. Throws `SeatRefusal`
 * `day-not-accepted` when the day is not accepted.
 */
export function planRelease(ctx: SeatContext): SeatPlan {
  const { series, seriesId, weekday: wd, request } = ctx;
  if (request.days[wd]?.status !== "accepted") throw new SeatRefusal("day-not-accepted");
  const b = new Builder();
  const seats = (series.openSeats?.[wd] ?? 0) + 1;
  b.plan.series = { seriesId, weekday: wd, openSeats: seats, openWeekdays: openWeekdaysAfter(series, wd, seats) };
  b.patch({ requestId: ctx.requestId, weekday: wd, status: "left" });
  b.scheduleFor(request.riderId).remove.push(scheduleEntryKey(seriesId, wd));
  b.plan.roster.push({ op: "remove", seriesId, weekday: wd, hostId: series.hostId, riderId: request.riderId, current: ctx.roster });
  return b.plan;
}
