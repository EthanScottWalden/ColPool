import { HttpsError, onCall, type CallableRequest } from "firebase-functions/v2/https";
import * as functionsLogger from "firebase-functions/logger";
import { getFirestore, type Firestore } from "firebase-admin/firestore";
import { adminApp } from "./admin.ts";
import { requireStudent } from "./shared/auth/requireStudent.ts";
import { COLLECTIONS } from "./shared/schema/collections.ts";
import { closeSeries, type CloseLogger } from "./shared/seats/index.ts";

// Callable `cancelSeries` (#46, TMP-38, ADR 0016): the host cancels their own series through the
// shared close step (`closeSeries`, ADR 0015). A repeat call on a cancelled series succeeds (it
// finishes any chunks a crash left). An ended series, or one the nightly job ended first, is refused.
// All `reason` strings are PROVISIONAL, as in ADR 0010. Logs: seriesId, kind, stage, counts only.

export type CancelSeriesResult = Record<string, never>;

export interface CancelSeriesDeps {
  db?: Firestore;
  now?: () => Date;
  logger?: CloseLogger;
  /** Test hook: passed to `closeSeries` (`afterStage`, `chunkWrites`, `maxTxWrites`). */
  closeOptions?: Parameters<typeof closeSeries>[4];
  /** Test hook: awaited after the series read and before the close, to line up a race with the nightly job. */
  afterRead?: () => Promise<void>;
}

const SERIES_ID_PATTERN = /^[A-Za-z0-9]{20}$/;

/** Same code and message, no reason, for a missing series and for a non-host caller. */
const notFound = () => new HttpsError("not-found", "Series not found.");
const notActive = () => new HttpsError("failed-precondition", "This series is no longer active.", { reason: "series-not-active" });

export function createCancelSeriesHandler(deps: CancelSeriesDeps = {}) {
  const logger: CloseLogger = deps.logger ?? functionsLogger;
  const nowFn = deps.now ?? (() => new Date());

  return async (request: CallableRequest<unknown>): Promise<CancelSeriesResult> => {
    const db = deps.db ?? getFirestore(adminApp());
    const uid = await requireStudent(request, db);
    const now = nowFn();

    const data = (typeof request.data === "object" && request.data !== null ? request.data : {}) as Record<string, unknown>;
    const seriesId = data["seriesId"];
    if (typeof seriesId !== "string" || !SERIES_ID_PATTERN.test(seriesId)) {
      throw new HttpsError("invalid-argument", "series-id-invalid", { reason: "series-id-invalid" });
    }

    const series = (await db.collection(COLLECTIONS.series).doc(seriesId).get()).data() as { hostId?: unknown; status?: unknown } | undefined;
    // A missing series and a caller who isn't the host get the same answer (RC-01).
    if (!series || series.hostId !== uid) throw notFound();
    if (series.status === "ended") throw notActive();

    try {
      await deps.afterRead?.();
      const close = await closeSeries(db, seriesId, "cancel", now, { ...deps.closeOptions, logger });
      // The nightly job ended it between the read above and the close.
      if (close.kind === "end") throw notActive();
      logger.info("cancel-series complete", { seriesId, kind: close.kind, stage: close.stage, writes: close.writes, chunks: close.chunks });
      return {};
    } catch (e) {
      if (e instanceof HttpsError) throw e;
      logger.error("cancel-series: close failed", { seriesId, kind: "cancel", name: e instanceof Error ? e.name : "unknown" });
      throw new HttpsError("internal", "Couldn't do that. Try again.");
    }
  };
}

export const cancelSeries = onCall({ region: "us-west2" }, createCancelSeriesHandler());
