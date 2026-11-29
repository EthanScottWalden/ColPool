import type { TimestampLike } from "./types.ts";
import type { Weekday } from "./weekday.ts";

// Request records (#35, docs/data-model.md §2.12, ADR 0010; lifecycle timestamps #26, ADR 0012).
// `status` and `createdAt` are final; #26 only adds values and optional fields. Every
// timestamp is a server timestamp. No names or other personal data are stored here.

/** Per-weekday request status (owner decision 2026-11-29). `accepted` means currently riding. */
export const REQUEST_DAY_STATUSES = [
  "pending",
  "accepted",
  "declined",
  "withdrawn",
  "left",
  "removed",
] as const;
export type RequestDayStatus = (typeof REQUEST_DAY_STATUSES)[number];

/**
 * Why a weekday was declined. `host` = manual decline; `full` (RC-15) and `conflict` (RC-32)
 * = automatic; `series-cancelled` / `series-ended` = pending weekdays closed by the series.
 */
export const DECLINE_REASONS = ["host", "full", "conflict", "series-cancelled", "series-ended"] as const;
export type DeclineReason = (typeof DECLINE_REASONS)[number];

/**
 * One weekday of a request. The requested time is the request's `createdAt` (all weekdays are
 * sent in one call), so there is no per-day `requestedAt`. Each timestamp is set once, by the
 * transaction that makes the transition.
 */
export interface RequestDayState {
  status: RequestDayStatus;
  acceptedAt?: TimestampLike;
  declinedAt?: TimestampLike;
  declineReason?: DeclineReason;
  withdrawnAt?: TimestampLike;
  leftAt?: TimestampLike;
  removedAt?: TimestampLike;
}

/** Allowed moves. Statuses only move forward; declined, withdrawn, left, removed are terminal (RC-16). */
export const DAY_TRANSITIONS: Readonly<Record<RequestDayStatus, readonly RequestDayStatus[]>> = {
  pending: ["accepted", "declined", "withdrawn"],
  accepted: ["left", "removed"],
  declined: [],
  withdrawn: [],
  left: [],
  removed: [],
};

export function canTransition(from: RequestDayStatus, to: RequestDayStatus): boolean {
  return DAY_TRANSITIONS[from].includes(to);
}

/** `requests/{seriesId}_{riderUid}`. Backend written; its rider and the series' host may read. */
export interface RequestDoc {
  seriesId: string;
  riderId: string;
  /** Copied from the series so rules can check the host without a second read. */
  hostId: string;
  /** The weekdays asked for, Monday-first. */
  weekdays: Weekday[];
  days: Partial<Record<Weekday, RequestDayState>>;
  createdAt: TimestampLike;
}

/** Deterministic id: one request per rider and series is enforced by this id (RC-15). */
export function requestId(seriesId: string, riderUid: string): string {
  if (!/^[A-Za-z0-9_-]+$/.test(seriesId)) throw new Error("seriesId must be a non-empty id");
  if (!/^[A-Za-z0-9_-]+$/.test(riderUid)) throw new Error("riderUid must be a non-empty id");
  return `${seriesId}_${riderUid}`;
}
