import { onSchedule } from "firebase-functions/v2/scheduler";
import * as functionsLogger from "firebase-functions/logger";
import { getFirestore, Timestamp, type Firestore } from "firebase-admin/firestore";
import { adminApp } from "./admin.ts";
import { COLLECTIONS } from "./shared/schema/collections.ts";
import { closeSeries, type CloseLogger } from "./shared/seats/index.ts";
import { pacificDateOf } from "./shared/time/index.ts";

// Scheduled `endSeries` (#47, TMP-39, ADR 0016): runs at 12:05 AM Pacific, ends every active series
// whose end date (a Pacific calendar date) is before today, and finishes any close that a crash left
// half done. All closing goes through `closeSeries` (ADR 0015). Idempotent: a repeat run only reads.
// Logs carry the series id, kind, stage and counts. Never a uid, name, address or email.

/** How far back the recovery pass looks for a closed series whose close may be unfinished. */
const RECOVERY_DAYS = 2;

export interface EndSeriesDeps {
  db?: Firestore;
  now?: () => Date;
  logger?: CloseLogger;
  /** Test hook: passed to every `closeSeries` call (`afterStage`, `chunkWrites`, `maxTxWrites`). */
  closeOptions?: Parameters<typeof closeSeries>[4];
}

export interface EndSeriesSummary {
  closed: number;
  recovered: number;
  failed: number;
}

export function createEndSeriesHandler(deps: EndSeriesDeps = {}) {
  const logger: CloseLogger = deps.logger ?? functionsLogger;
  const nowFn = deps.now ?? (() => new Date());

  return async (): Promise<EndSeriesSummary> => {
    const db = deps.db ?? getFirestore(adminApp());
    const now = nowFn();
    const today = pacificDateOf(now);
    const series = db.collection(COLLECTIONS.series);
    const summary: EndSeriesSummary = { closed: 0, recovered: 0, failed: 0 };

    const run = async (seriesId: string, kind: "end" | "cancel", counter: "closed" | "recovered") => {
      try {
        await closeSeries(db, seriesId, kind, now, { ...deps.closeOptions, logger });
        // `recovered` counts series re-checked by the recovery pass; a finished close only reads.
        summary[counter]++;
      } catch (e) {
        summary.failed++;
        logger.error("end-series: close failed", { seriesId, kind, name: e instanceof Error ? e.name : "unknown" });
      }
    };

    // Main pass: active series whose end date has passed. `endDate` is "YYYY-MM-DD", so string order is date order.
    const active = await series.where("status", "==", "active").get();
    const due = active.docs.filter((d) => {
      const end = (d.data() as { endDate?: unknown }).endDate;
      return typeof end === "string" && end < today;
    });
    for (const d of due) await run(d.id, "end", "closed");

    // Recovery pass: series closed in the last days whose staged close may not have finished.
    const since = Timestamp.fromMillis(now.getTime() - RECOVERY_DAYS * 24 * 3600 * 1000);
    const recent = new Map<string, "end" | "cancel">();
    for (const [field, kind] of [["cancelledAt", "cancel"], ["endedAt", "end"]] as const) {
      const snap = await series.where(field, ">=", since).get();
      for (const d of snap.docs) recent.set(d.id, kind);
    }
    const justClosed = new Set(due.map((d) => d.id));
    for (const [id, kind] of recent) if (!justClosed.has(id)) await run(id, kind, "recovered");

    logger.info("end-series complete", { ...summary });
    if (summary.failed > 0) throw new Error(`end-series: ${summary.failed} series failed`);
    return summary;
  };
}

export const endSeries = onSchedule(
  { schedule: "5 0 * * *", timeZone: "America/Los_Angeles", region: "us-west2", timeoutSeconds: 540, retryCount: 3 },
  async () => {
    await createEndSeriesHandler()();
  },
);
