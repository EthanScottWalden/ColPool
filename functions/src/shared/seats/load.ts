// Reads for one seat change (ADR 0013). All reads happen here, inside the transaction, before
// any write. `applySeatPlan` writes; the planners in plan.ts are pure.

import type { Firestore, Transaction } from "firebase-admin/firestore";
import { COLLECTIONS } from "../schema/collections.ts";
import { requestId as requestIdOf, type RequestDoc } from "../schema/request.ts";
import type { SeriesDoc } from "../schema/series.ts";
import type { ProfileDoc, RosterDoc, ScheduleDoc } from "../schema/types.ts";
import type { Weekday } from "../schema/weekday.ts";
import { pacificDateOf } from "../time/pacific.ts";
import { readRoster } from "../roster/index.ts";
import {
  pendingConflictEntries,
  SeatDataError,
  SeatRefusal,
  type ConflictTarget,
  type SeatContext,
  type SeatKind,
  type SeatRequestRef,
} from "./plan.ts";

export interface LoadSeatOptions {
  kind: SeatKind;
  requestId: string;
  /** Accept and decline: the weekday. Exit ignores it. */
  weekday?: Weekday;
  /** Exit only: the weekdays to end, or "all" for every accepted or pending weekday of the request. */
  weekdays?: Weekday[] | "all";
  /** Server clock; used for the "today" boundary of the conflict lookup. */
  now: Date;
  /**
   * Called as soon as the request and the series are read, before any further read. Throw to
   * stop (authorization and state checks live in the caller). Either value is null when missing.
   */
  guard?: (found: { request: RequestDoc | null; series: SeriesDoc | null }) => void;
  /** Test hook: runs after the first reads and before the last, to line transactions up. */
  afterReads?: () => Promise<void>;
}

/**
 * Read order: (1) the request, (2) the series, (3) in parallel the rider's schedule, the host's
 * profile and, for accept and release, this weekday's roster, (4) on an accept that takes the
 * last seat, the other pending requests of the series (filtered in memory, no new index), (5) on
 * accept, each conflicting pending request of the rider in another series with its series and host.
 */
export async function loadSeatContext(tx: Transaction, db: Firestore, o: LoadSeatOptions): Promise<SeatContext> {
  const requestSnap = await tx.get(db.collection(COLLECTIONS.requests).doc(o.requestId));
  const request = requestSnap.exists ? (requestSnap.data() as RequestDoc) : null;
  const seriesSnap = request ? await tx.get(db.collection(COLLECTIONS.series).doc(request.seriesId)) : null;
  const series = seriesSnap?.exists ? (seriesSnap.data() as SeriesDoc) : null;
  o.guard?.({ request, series });
  if (!request || !series) throw new SeatRefusal("not-found");
  const seriesId = request.seriesId;

  if (o.kind === "exit") return loadExit(tx, db, o, request, series);
  const wd = o.weekday as Weekday;

  const [scheduleSnap, hostSnap, roster] = await Promise.all([
    tx.get(db.collection(COLLECTIONS.schedules).doc(request.riderId)),
    tx.get(db.collection(COLLECTIONS.profiles).doc(series.hostId)),
    o.kind === "decline" ? Promise.resolve<RosterDoc | null>(null) : readRoster(tx, db, seriesId, wd),
  ]);
  if (!hostSnap.exists) throw new SeatDataError("host profile");
  const hostProfile = hostSnap.data() as ProfileDoc;
  const schedule = (scheduleSnap.data() as ScheduleDoc | undefined)?.entries ?? {};
  await o.afterReads?.();

  let fullCandidates: SeatRequestRef[] = [];
  let conflictTargets: ConflictTarget[] = [];
  if (o.kind === "accept") {
    if ((series.openSeats?.[wd] ?? 0) === 1) {
      const q = await tx.get(db.collection(COLLECTIONS.requests).where("seriesId", "==", seriesId));
      fullCandidates = q.docs
        .filter((d) => d.id !== o.requestId && (d.data() as RequestDoc).days?.[wd]?.status === "pending")
        .map((d) => ({ requestId: d.id, request: d.data() as RequestDoc }));
    }
    const today = pacificDateOf(o.now);
    const entries = pendingConflictEntries(
      schedule, seriesId, wd, { weekdays: [wd], startDate: series.startDate, endDate: series.endDate }, today,
    );
    const loaded = await Promise.all(entries.map((e) => loadConflictTarget(tx, db, request.riderId, e.seriesId, wd)));
    conflictTargets = loaded.filter((t): t is ConflictTarget => t !== null);
  }
  return { kind: o.kind, requestId: o.requestId, weekday: wd, seriesId, request, series, schedule, hostProfile, roster, exitDays: [], rosters: {}, riderProfile: null, fullCandidates, conflictTargets };
}

/** Exit reads: the host's and rider's profiles and one roster per accepted exit weekday, all in parallel. */
async function loadExit(tx: Transaction, db: Firestore, o: LoadSeatOptions, request: RequestDoc, series: SeriesDoc): Promise<SeatContext> {
  const seriesId = request.seriesId;
  const live = (w: Weekday) => request.days?.[w]?.status === "accepted" || request.days?.[w]?.status === "pending";
  const exitDays = o.weekdays === "all" ? request.weekdays.filter(live) : (o.weekdays ?? []);
  const accepted = exitDays.filter((w) => request.days?.[w]?.status === "accepted");
  const [hostSnap, riderSnap, ...rosterList] = await Promise.all([
    tx.get(db.collection(COLLECTIONS.profiles).doc(series.hostId)),
    tx.get(db.collection(COLLECTIONS.profiles).doc(request.riderId)),
    ...accepted.map((w) => readRoster(tx, db, seriesId, w)),
  ]);
  if (!hostSnap.exists) throw new SeatDataError("host profile");
  const rosters: Partial<Record<Weekday, RosterDoc | null>> = {};
  accepted.forEach((w, i) => { rosters[w] = rosterList[i] ?? null; });
  await o.afterReads?.();
  return {
    kind: "exit", requestId: o.requestId, weekday: exitDays[0] ?? request.weekdays[0] as Weekday, seriesId, request, series, schedule: {},
    hostProfile: hostSnap.data() as ProfileDoc, roster: null, exitDays, rosters,
    riderProfile: riderSnap.exists ? (riderSnap.data() as ProfileDoc) : null, fullCandidates: [], conflictTargets: [],
  };
}

async function loadConflictTarget(
  tx: Transaction,
  db: Firestore,
  riderId: string,
  otherSeriesId: string,
  wd: Weekday,
): Promise<ConflictTarget | null> {
  const id = requestIdOf(otherSeriesId, riderId);
  const [reqSnap, seriesSnap] = await Promise.all([
    tx.get(db.collection(COLLECTIONS.requests).doc(id)),
    tx.get(db.collection(COLLECTIONS.series).doc(otherSeriesId)),
  ]);
  // The schedule is a lookup copy: only a request that really has this weekday pending is declined.
  if (!reqSnap.exists || !seriesSnap.exists) return null;
  const request = reqSnap.data() as RequestDoc;
  if (request.days?.[wd]?.status !== "pending") return null;
  const series = seriesSnap.data() as SeriesDoc;
  const hostSnap = await tx.get(db.collection(COLLECTIONS.profiles).doc(series.hostId));
  if (!hostSnap.exists) throw new SeatDataError("host profile");
  return { requestId: id, request, series, hostProfile: hostSnap.data() as ProfileDoc };
}
