// Profile-access deltas (ADR 0002 §3, ADR 0013). `profileAccess/{ownerId}.viewers[viewerId]` is a
// set of reason keys; a viewer can read the owner's profile while the set is not empty. Reasons
// are sets, not counters, so adding twice is harmless and dropping a missing reason is too.
//
// The reason keys (`req:`, `co:`) come from `schema/keys.ts`. This module only turns a list of
// deltas into one merge write per owner. It never reads. Used by the seat path (#40); #41 to #44
// reuse it. sendRequest and postSeries still write their own grants (unchanged by #40).

import { FieldValue, type Firestore, type Transaction } from "firebase-admin/firestore";
import { COLLECTIONS } from "../schema/collections.ts";

export interface AccessDelta {
  /** Whose profile is being shared. */
  ownerId: string;
  /** Who gets (or loses) the right to read it. */
  viewerId: string;
  reason: string;
  op: "add" | "drop";
}

/** Both directions at once: `a` and `b` can each read the other's profile for `reason`. */
export function symmetricDeltas(a: string, b: string, reason: string, op: "add" | "drop"): AccessDelta[] {
  return [
    { ownerId: a, viewerId: b, reason, op },
    { ownerId: b, viewerId: a, reason, op },
  ];
}

/** Number of documents `applyAccessDeltas` writes: one per owner. */
export function countAccessWrites(deltas: readonly AccessDelta[]): number {
  return new Set(deltas.map((d) => d.ownerId)).size;
}

/** One merge write per owner. A later delta for the same owner, viewer and reason wins. Does not read. */
export function applyAccessDeltas(tx: Transaction, db: Firestore, deltas: readonly AccessDelta[]): void {
  const byOwner = new Map<string, Record<string, Record<string, true | FieldValue>>>();
  for (const d of deltas) {
    const viewers = byOwner.get(d.ownerId) ?? {};
    const reasons = viewers[d.viewerId] ?? {};
    reasons[d.reason] = d.op === "add" ? true : FieldValue.delete();
    viewers[d.viewerId] = reasons;
    byOwner.set(d.ownerId, viewers);
  }
  for (const [ownerId, viewers] of byOwner) {
    tx.set(db.collection(COLLECTIONS.profileAccess).doc(ownerId), { viewers }, { merge: true });
  }
}
