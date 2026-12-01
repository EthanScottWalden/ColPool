// Close step of the seat path (ADR 0015, covered by the ADR 0013 ruling of 2026-11-30). The one
// entry point #46 (cancel) and #47 (daily end job) call. Reads and writes go through the same
// loaders, planners and `applySeatPlan` as every other seat change.
//
// How it works:
// 1. Transaction 1 reads everything (`loadClose`). While the series is `active` it plans the whole
//    close. At or under the write limit it applies that plan in this one transaction and is done.
//    Over the limit it applies only the part that ends access (series status and time, every
//    `req:` and `co:` drop, the host's `activeHostedSeries`), so RC-01 access is gone at once.
// 2. Staged only: follow-up chunks of at most `CLOSE_CHUNK_WRITES` writes each, one transaction
//    per chunk. A chunk re-reads its people and plans only what is still missing: pending days
//    still pending, schedule entries still present, a notification not yet created. Applying a
//    chunk twice therefore changes nothing, and every notification insert is guarded by that read.
// 3. Transaction 1 flips the status, so a retry sees a closed series. It does not stop there: a
//    closed series goes straight to the chunk phase (kind taken from its status). A retry after a
//    crash between chunks continues where it stopped; a retry of a finished close finds nothing
//    to do. A series closed in one transaction runs the same cheap check and writes nothing.
//
// Logs carry the series id, the kind, counts and the stage. Never a uid, name, address or email.

import { type Firestore } from "firebase-admin/firestore";
import { COLLECTIONS } from "../schema/collections.ts";
import type { RequestDoc } from "../schema/request.ts";
import { applySeatPlan, countSeatWrites } from "./apply.ts";
import { loadClose, loadCloseChunk } from "./load.ts";
import { MAX_TX_WRITES, planCloseAtomic, planCloseChunk, planCloseSeries, SeatWriteLimitError, type CloseKind } from "./plan.ts";

/** Writes one follow-up chunk aims for (a rider costs at most 3: request, schedule, notification). */
export const CLOSE_CHUNK_WRITES = 400;

export interface CloseLogger {
  info(message: string, data?: Record<string, unknown>): void;
  error(message: string, data?: Record<string, unknown>): void;
}

export interface CloseOptions {
  logger?: CloseLogger;
  /** Test override: the write count above which the close is staged (default 500). */
  maxTxWrites?: number;
  /** Test override: writes per follow-up chunk (default 400). */
  chunkWrites?: number;
  /** Test hook, awaited after transaction 1 ("atomic") and after each chunk (its index). Throw to simulate a crash. */
  afterStage?: (stage: "atomic" | number) => Promise<void>;
}

export interface CloseResult {
  /** `single`: one transaction. `staged`: transaction 1 plus chunks. `resumed`: the series was already closed; chunks only. */
  stage: "single" | "staged" | "resumed" | "not-found";
  kind: CloseKind;
  /** Writes of the single transaction, or of transaction 1 when staged. */
  writes: number;
  chunks: number;
}

const live = (r: RequestDoc) => Object.values(r.days ?? {}).some((d) => d?.status === "pending" || d?.status === "accepted");

export async function closeSeries(
  db: Firestore,
  seriesId: string,
  kind: CloseKind,
  now: Date,
  opts: CloseOptions = {},
): Promise<CloseResult> {
  const limit = opts.maxTxWrites ?? MAX_TX_WRITES;
  const log = opts.logger;

  const first = await db.runTransaction(async (tx) => {
    const ctx = await loadClose(tx, db, { seriesId, now });
    if (!ctx) return { stage: "not-found" as const, kind, writes: 0 };
    if (ctx.series.status !== "active") {
      return { stage: "resumed" as const, kind: (ctx.series.status === "cancelled" ? "cancel" : "end") as CloseKind, writes: 0 };
    }
    const full = planCloseSeries(ctx, kind);
    const total = countSeatWrites(full);
    if (total <= limit) return { stage: "single" as const, kind, writes: applySeatPlan(tx, db, full) };
    const atomic = planCloseAtomic(ctx, kind);
    const n = countSeatWrites(atomic);
    if (n > MAX_TX_WRITES) throw new SeatWriteLimitError(n);
    return { stage: "staged" as const, kind, writes: applySeatPlan(tx, db, atomic) };
  });
  log?.info("close-series transaction 1", { seriesId, kind: first.kind, stage: first.stage, writes: first.writes });
  if (first.stage === "not-found") return { ...first, chunks: 0 };
  if (first.stage === "single") return { ...first, chunks: 0 };
  await opts.afterStage?.("atomic");

  const k = first.kind;
  // The candidates are read outside a transaction; each chunk re-reads its own requests.
  const snap = await db.collection(COLLECTIONS.requests).where("seriesId", "==", seriesId).get();
  const ids = snap.docs.filter((d) => live(d.data() as RequestDoc)).map((d) => d.id);
  const budget = opts.chunkWrites ?? CLOSE_CHUNK_WRITES;
  const perChunk = Math.max(1, Math.floor((budget - 2) / 3));
  let chunks = 0;
  for (let at = 0; at === 0 || at < ids.length; at += perChunk) {
    const requestIds = ids.slice(at, at + perChunk);
    const written = await db.runTransaction(async (tx) => {
      const ctx = await loadCloseChunk(tx, db, { seriesId, kind: k, requestIds, includeHost: at === 0 });
      if (!ctx) return 0;
      return applySeatPlan(tx, db, planCloseChunk(ctx, k));
    });
    log?.info("close-series chunk", { seriesId, kind: k, stage: "chunk", chunk: chunks, riders: requestIds.length, writes: written });
    await opts.afterStage?.(chunks);
    chunks++;
  }
  return { ...first, chunks };
}
