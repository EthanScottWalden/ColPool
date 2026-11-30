// The one way to write a weekday roster (contract #166, docs/adr/0011-weekday-rosters.md).
// Called by the seat path (#40 accept, #41 remove, #42 leave) inside the same transaction as
// the seat change. No lifecycle function calls it yet.
//
// Firestore transactions need every read before the first write. These helpers never read on
// their own. The caller reads the roster first with `readRoster` (with the other reads of the
// seat transaction), then passes the result to the add or remove call.
//
// NOT done here: the `co:<seriesId>:<weekday>` profile-access reasons (ADR 0002 §3, RC-01 case 4)
// must change in the same transaction as the roster. The seat path (ADR 0013) does that for accept
// (#40); remove and leave do the same (#41, #42, ADR 0014). A caller that changes the roster without it leaves
// profile access wrong.

import { FieldValue, type DocumentReference, type Firestore, type Transaction } from "firebase-admin/firestore";
import { COLLECTIONS, ROSTERS_SUBCOLLECTION } from "../schema/collections.ts";
import { SERIES_LIMITS } from "../schema/limits.ts";
import { ROSTER_FIELDS } from "../schema/keys.ts";
import type { RosterDoc } from "../schema/types.ts";
import { isWeekday, type Weekday } from "../schema/weekday.ts";

/** The roster is at its limit and the rider is not already on it. */
export class RosterFullError extends Error {
  constructor(seriesId: string, weekday: Weekday) {
    super(`roster for ${seriesId} ${weekday} already has ${SERIES_LIMITS.ridersMax} riders`);
    this.name = "RosterFullError";
  }
}

const ID_PATTERN = /^[A-Za-z0-9_-]+$/;

function check(seriesId: string, weekday: string, ...uids: string[]): void {
  if (!ID_PATTERN.test(seriesId)) throw new Error("seriesId must be a non-empty id");
  if (!isWeekday(weekday)) throw new Error(`weekday must be one of mon..sun, got "${weekday}"`);
  for (const u of uids) if (!ID_PATTERN.test(u)) throw new Error("uid must be a non-empty id");
}

export function rosterRef(db: Firestore, seriesId: string, weekday: Weekday): DocumentReference {
  check(seriesId, weekday);
  return db.collection(COLLECTIONS.series).doc(seriesId).collection(ROSTERS_SUBCOLLECTION).doc(weekday);
}

/** Reads one roster inside the transaction. Returns null when it does not exist yet. */
export async function readRoster(
  tx: Transaction,
  db: Firestore,
  seriesId: string,
  weekday: Weekday,
): Promise<RosterDoc | null> {
  const snap = await tx.get(rosterRef(db, seriesId, weekday));
  return snap.exists ? (snap.data() as RosterDoc) : null;
}

/**
 * Adds `riderId` to the roster of one weekday. `current` is the result of `readRoster` in the
 * same transaction. Lazily creates the doc with a merge write that sets `hostId`. Adding a rider
 * who is already listed writes nothing. Throws `RosterFullError` (before writing) when adding
 * would exceed 6 riders. Does not read.
 */
export function addRosterRider(
  tx: Transaction,
  db: Firestore,
  seriesId: string,
  weekday: Weekday,
  hostId: string,
  riderId: string,
  current: RosterDoc | null,
): void {
  check(seriesId, weekday, hostId, riderId);
  const riders = current?.riderIds ?? [];
  if (riders.includes(riderId)) return;
  if (riders.length >= SERIES_LIMITS.ridersMax) throw new RosterFullError(seriesId, weekday);
  tx.set(
    rosterRef(db, seriesId, weekday),
    { [ROSTER_FIELDS.hostId]: hostId, [ROSTER_FIELDS.riderIds]: FieldValue.arrayUnion(riderId) },
    { merge: true },
  );
}

/**
 * Removes `riderId` from the roster of one weekday (remove, leave). `current` is the result of
 * `readRoster` in the same transaction. Writes nothing if the roster or the rider is missing.
 * The doc is kept even when it becomes empty (nothing is deleted). Does not read.
 */
export function removeRosterRider(
  tx: Transaction,
  db: Firestore,
  seriesId: string,
  weekday: Weekday,
  riderId: string,
  current: RosterDoc | null,
): void {
  check(seriesId, weekday, riderId);
  if (!current?.riderIds?.includes(riderId)) return;
  tx.update(rosterRef(db, seriesId, weekday), { [ROSTER_FIELDS.riderIds]: FieldValue.arrayRemove(riderId) });
}
