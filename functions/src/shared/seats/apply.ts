// The only code that writes for a seat change (ADR 0013). Call it after every read.

import { FieldValue, type Firestore, type Transaction } from "firebase-admin/firestore";
import { applyAccessDeltas, countAccessWrites } from "../access/index.ts";
import { writeNotification } from "../notifications/index.ts";
import { addRosterRider, removeRosterRider } from "../roster/index.ts";
import { COLLECTIONS } from "../schema/collections.ts";
import { MAX_TX_WRITES, SeatWriteLimitError, type SeatPlan } from "./plan.ts";

/** Documents the plan writes: one each for the series, every request, schedule, access owner, roster op and notification. */
export function countSeatWrites(plan: SeatPlan): number {
  return (
    (plan.series ? 1 : 0) +
    new Set(plan.requestDays.map((p) => p.requestId)).size +
    plan.schedule.length +
    plan.roster.length +
    countAccessWrites(plan.access, plan.hostedDrops) +
    plan.notifications.length
  );
}

/** Applies the plan. Throws `SeatWriteLimitError` before writing when it would pass 500 writes. */
export function applySeatPlan(tx: Transaction, db: Firestore, plan: SeatPlan): number {
  const writes = countSeatWrites(plan);
  if (writes > MAX_TX_WRITES) throw new SeatWriteLimitError(writes);

  // Roster first: it can throw RosterFullError, so nothing else has been queued yet.
  for (const r of plan.roster) {
    if (r.op === "add") addRosterRider(tx, db, r.seriesId, r.weekday, r.hostId, r.riderId, r.current);
    else removeRosterRider(tx, db, r.seriesId, r.weekday, r.riderId, r.current);
  }
  if (plan.series) {
    const s = plan.series;
    const fields: Record<string, unknown> = { openWeekdays: s.openWeekdays };
    for (const [wd, n] of Object.entries(s.openSeats)) fields[`openSeats.${wd}`] = n;
    if (s.close) {
      fields["status"] = s.close === "cancel" ? "cancelled" : "ended";
      fields[s.close === "cancel" ? "cancelledAt" : "endedAt"] = FieldValue.serverTimestamp();
    }
    tx.update(db.collection(COLLECTIONS.series).doc(s.seriesId), fields);
  }
  // Dotted paths, so a later status keeps the earlier timestamps (acceptedAt stays after a leave).
  const byRequest = new Map<string, Record<string, unknown>>();
  for (const p of plan.requestDays) {
    const f = byRequest.get(p.requestId) ?? {};
    const k = `days.${p.weekday}`;
    f[`${k}.status`] = p.status;
    switch (p.status) {
      case "accepted": f[`${k}.acceptedAt`] = FieldValue.serverTimestamp(); break;
      case "declined":
        f[`${k}.declineReason`] = p.declineReason;
        f[`${k}.declinedAt`] = FieldValue.serverTimestamp();
        break;
      case "withdrawn": f[`${k}.withdrawnAt`] = FieldValue.serverTimestamp(); break;
      case "left": f[`${k}.leftAt`] = FieldValue.serverTimestamp(); break;
      case "removed": f[`${k}.removedAt`] = FieldValue.serverTimestamp(); break;
    }
    byRequest.set(p.requestId, f);
  }
  for (const [id, fields] of byRequest) tx.update(db.collection(COLLECTIONS.requests).doc(id), fields);
  for (const s of plan.schedule) {
    const entries: Record<string, unknown> = { ...s.set };
    for (const key of s.remove) entries[key] = FieldValue.delete();
    tx.set(db.collection(COLLECTIONS.schedules).doc(s.uid), { entries }, { merge: true });
  }
  applyAccessDeltas(tx, db, plan.access, plan.hostedDrops);
  for (const n of plan.notifications) writeNotification(tx, db, n.recipientUid, n.event);
  return writes;
}
