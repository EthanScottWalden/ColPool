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

/** The host's `activeHostedSeries[seriesId]` (RC-01 case 1), dropped when the series closes. */
export interface HostedDrop {
  hostId: string;
  seriesId: string;
}

/** Number of documents `applyAccessDeltas` writes: one per owner (a host's hosted-series drop shares the host's doc). */
export function countAccessWrites(deltas: readonly AccessDelta[], hostedDrops: readonly HostedDrop[] = []): number {
  return new Set([...deltas.map((d) => d.ownerId), ...hostedDrops.map((h) => h.hostId)]).size;
}

interface OwnerWrite {
  viewers?: Record<string, Record<string, true | FieldValue>>;
  activeHostedSeries?: Record<string, FieldValue>;
}

/**
 * One merge write per owner. A later delta for the same owner, viewer and reason wins. Does not read.
 * `hostedDrops` removes `activeHostedSeries[seriesId]` (the close step, ADR 0015); `postSeries` is
 * still the only writer that adds it. Dropping a missing key is harmless.
 */
export function applyAccessDeltas(
  tx: Transaction,
  db: Firestore,
  deltas: readonly AccessDelta[],
  hostedDrops: readonly HostedDrop[] = [],
): void {
  const byOwner = new Map<string, OwnerWrite>();
  for (const d of deltas) {
    const w = byOwner.get(d.ownerId) ?? {};
    const viewers = (w.viewers ??= {});
    const reasons = viewers[d.viewerId] ?? {};
    reasons[d.reason] = d.op === "add" ? true : FieldValue.delete();
    viewers[d.viewerId] = reasons;
    byOwner.set(d.ownerId, w);
  }
  for (const h of hostedDrops) {
    const w = byOwner.get(h.hostId) ?? {};
    (w.activeHostedSeries ??= {})[h.seriesId] = FieldValue.delete();
    byOwner.set(h.hostId, w);
  }
  for (const [ownerId, write] of byOwner) {
    tx.set(db.collection(COLLECTIONS.profileAccess).doc(ownerId), write, { merge: true });
  }
}
