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
  planAccept,
  planDecline,
  SeatDataError,
  SeatRefusal,
  SeatWriteLimitError,
  type SeatPlan,
} from "./shared/seats/index.ts";

// Callable `decideRequestDay` (#40, TMP-32, ADR 0013): the host accepts or declines one pending
// weekday of a request. Seats, request state, schedule, roster, profile access and the rider's
// notifications change together in one transaction, through the shared seat path.
// All `reason` strings are PROVISIONAL, as in ADR 0010.

export interface DecideRequestDayResult {
  status: "accepted" | "declined";
}

export interface DecideRequestDayLogger {
  info(message: string, data?: Record<string, unknown>): void;
  error(message: string, data?: Record<string, unknown>): void;
}

export interface DecideRequestDayDeps {
  db?: Firestore;
  now?: () => Date;
  logger?: DecideRequestDayLogger;
  /** Test hook: awaited inside the transaction after the first reads, to line up a race. */
  afterReads?: () => Promise<void>;
}

// Request ids are `<seriesId>_<riderUid>`.
const REQUEST_ID_PATTERN = /^[A-Za-z0-9]{20}_[A-Za-z0-9_-]+$/;

const internal = () => new HttpsError("internal", "Something went wrong. Try again.");
/** Same code and message, no reason, for a missing request and for a non-host caller. */
const notFound = () => new HttpsError("not-found", "Request not found.");
const fail = (reason: string, message: string) => new HttpsError("failed-precondition", message, { reason });

export function createDecideRequestDayHandler(deps: DecideRequestDayDeps = {}) {
  const logger: DecideRequestDayLogger = deps.logger ?? functionsLogger;
  const nowFn = deps.now ?? (() => new Date());

  return async (request: CallableRequest<unknown>): Promise<DecideRequestDayResult> => {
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
    const decision = data["decision"];
    if (decision !== "accept" && decision !== "decline") {
      throw new HttpsError("invalid-argument", "decision-invalid", { reason: "decision-invalid" });
    }
    const target = decision === "accept" ? "accepted" : "declined";

    try {
      const { status, writes, seriesId } = await db.runTransaction(async (tx) => {
        const ctx = await loadSeatContext(tx, db, {
          kind: decision,
          requestId,
          weekday,
          now,
          afterReads: deps.afterReads,
          guard: ({ request: req, series }) => {
            // A missing request and a caller who isn't the host get the same answer, so nobody can
            // probe `{seriesId}_{riderUid}` to learn whether a rider requested a series (RC-01).
            if (!req) throw notFound();
            if (!series) {
              logger.error("decide-request-day: series missing for request", { seriesId: req.seriesId });
              throw internal();
            }
            // The host comes from the series read in this transaction, never from the input.
            if (series.hostId !== uid) throw notFound();
            if (series.status !== "active") throw fail("series-not-active", "This series isn't active.");
            const day = req.days?.[weekday];
            if (!day) throw fail("day-not-requested", "That day wasn't requested.");
            if (!canTransition(day.status, target)) throw fail("day-not-pending", "That day was already decided.");
          },
        });
        let plan: SeatPlan;
        try {
          plan = decision === "accept" ? planAccept(ctx, now) : planDecline(ctx);
        } catch (e) {
          if (e instanceof SeatRefusal) throw fail(e.reason, "That day can't be accepted.");
          throw e;
        }
        const writes = applySeatPlan(tx, db, plan);
        return { status: target as DecideRequestDayResult["status"], writes, seriesId: ctx.seriesId };
      });
      logger.info("decide-request-day complete", { seriesId, weekday, decision, writes });
      return { status };
    } catch (e) {
      if (e instanceof HttpsError) throw e;
      if (e instanceof SeatDataError || e instanceof RosterFullError || e instanceof SeatWriteLimitError) {
        logger.error("decide-request-day: internal", { name: e.name, message: e.message });
      } else {
        logger.error("decide-request-day: unexpected", { name: e instanceof Error ? e.name : "unknown" });
      }
      throw internal();
    }
  };
}

export const decideRequestDay = onCall({ region: "us-west2" }, createDecideRequestDayHandler());
