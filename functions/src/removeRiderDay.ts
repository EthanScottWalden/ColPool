import { HttpsError, onCall, type CallableRequest } from "firebase-functions/v2/https";
import * as functionsLogger from "firebase-functions/logger";
import { getFirestore, type Firestore } from "firebase-admin/firestore";
import { adminApp } from "./admin.ts";
import { requireStudent } from "./shared/auth/requireStudent.ts";
import { RosterFullError } from "./shared/roster/index.ts";
import { canTransition } from "./shared/schema/request.ts";
import { isWeekday } from "./shared/schema/weekday.ts";
import {
  applySeatPlan,
  loadSeatContext,
  planRemove,
  SeatDataError,
  SeatRefusal,
  SeatWriteLimitError,
} from "./shared/seats/index.ts";

// Callable `removeRiderDay` (#41, TMP-33, ADR 0014): the host removes a rider from one accepted
// weekday through the shared seat path. The seat reopens, the day becomes `removed` (final, so the
// rider can't rejoin), and the rider is told. The host gets no notification.
// All `reason` strings are PROVISIONAL, as in ADR 0010.

export interface RemoveRiderDayResult {
  status: "removed";
}

export interface RemoveRiderDayLogger {
  info(message: string, data?: Record<string, unknown>): void;
  error(message: string, data?: Record<string, unknown>): void;
}

export interface RemoveRiderDayDeps {
  db?: Firestore;
  now?: () => Date;
  logger?: RemoveRiderDayLogger;
  /** Test hook: awaited inside the transaction after the first reads, to line up a race. */
  afterReads?: () => Promise<void>;
}

// Request ids are `<seriesId>_<riderUid>`.
const REQUEST_ID_PATTERN = /^[A-Za-z0-9]{20}_[A-Za-z0-9_-]+$/;

const internal = () => new HttpsError("internal", "Something went wrong. Try again.");
/** Same code and message, no reason, for a missing request and for a non-host caller. */
const notFound = () => new HttpsError("not-found", "Request not found.");
const fail = (reason: string, message: string) => new HttpsError("failed-precondition", message, { reason });

export function createRemoveRiderDayHandler(deps: RemoveRiderDayDeps = {}) {
  const logger: RemoveRiderDayLogger = deps.logger ?? functionsLogger;
  const nowFn = deps.now ?? (() => new Date());

  return async (request: CallableRequest<unknown>): Promise<RemoveRiderDayResult> => {
    const db = deps.db ?? getFirestore(adminApp());
    const uid = await requireStudent(request, db);
    const now = nowFn();

    const data = (typeof request.data === "object" && request.data !== null ? request.data : {}) as Record<string, unknown>;
    const requestId = data["requestId"];
    if (typeof requestId !== "string" || !REQUEST_ID_PATTERN.test(requestId)) {
      throw new HttpsError("invalid-argument", "request-id-invalid", { reason: "request-id-invalid" });
    }
    const weekday = data["weekday"];
    if (!isWeekday(weekday)) throw new HttpsError("invalid-argument", "weekday-invalid", { reason: "weekday-invalid" });

    try {
      const { writes, seriesId } = await db.runTransaction(async (tx) => {
        const ctx = await loadSeatContext(tx, db, {
          kind: "exit",
          requestId,
          weekdays: [weekday],
          now,
          afterReads: deps.afterReads,
          guard: ({ request: req, series }) => {
            // A missing request and a caller who isn't the host get the same answer (RC-01).
            if (!req) throw notFound();
            if (!series) {
              logger.error("remove-rider-day: series missing for request", { seriesId: req.seriesId });
              throw internal();
            }
            // The host comes from the series read in this transaction, never from the input.
            if (series.hostId !== uid) throw notFound();
            if (series.status !== "active") throw fail("series-not-active", "This series isn't active.");
            const day = req.days?.[weekday];
            if (!day) throw fail("day-not-requested", "That day wasn't requested.");
            if (!canTransition(day.status, "removed")) throw fail("day-not-accepted", "That rider isn't on that day.");
          },
        });
        let writes: number;
        try {
          writes = applySeatPlan(tx, db, planRemove(ctx));
        } catch (e) {
          if (e instanceof SeatRefusal) throw fail(e.reason, "That rider isn't on that day.");
          throw e;
        }
        return { writes, seriesId: ctx.seriesId };
      });
      logger.info("remove-rider-day complete", { seriesId, weekday, writes });
      return { status: "removed" };
    } catch (e) {
      if (e instanceof HttpsError) throw e;
      if (e instanceof SeatDataError || e instanceof RosterFullError || e instanceof SeatWriteLimitError) {
        logger.error("remove-rider-day: internal", { name: e.name, message: e.message });
      } else {
        logger.error("remove-rider-day: unexpected", { name: e instanceof Error ? e.name : "unknown" });
      }
      throw internal();
    }
  };
}

export const removeRiderDay = onCall({ region: "us-west2" }, createRemoveRiderDayHandler());
