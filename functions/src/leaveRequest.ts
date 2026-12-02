import { HttpsError, onCall, type CallableRequest } from "firebase-functions/v2/https";
import * as functionsLogger from "firebase-functions/logger";
import { getFirestore, type Firestore } from "firebase-admin/firestore";
import { adminApp } from "./admin.ts";
import { requireStudent } from "./shared/auth/requireStudent.ts";
import { RosterFullError } from "./shared/roster/index.ts";
import { COLLECTIONS } from "./shared/schema/collections.ts";
import { canTransition, requestId as requestIdOf } from "./shared/schema/request.ts";
import { isWeekday, type Weekday } from "./shared/schema/weekday.ts";
import {
  applySeatPlan,
  loadSeatContext,
  planLeave,
  SeatDataError,
  SeatRefusal,
  SeatWriteLimitError,
} from "./shared/seats/index.ts";

// Callable `leaveRequest` (#42, TMP-34, ADR 0014): the rider leaves accepted weekdays and withdraws
// pending ones, one day, all, all accepted or all pending, through the shared seat path. Each day becomes `left` or
// `withdrawn` (final, so no rejoining). The host gets one notification per kind.
// The request id is built from the caller's uid, so the caller can only touch their own request.
// All `reason` strings are PROVISIONAL, as in ADR 0010.

export type LeaveOutcome = "left" | "withdrawn";

export interface LeaveRequestResult {
  days: Partial<Record<Weekday, LeaveOutcome>>;
}

export interface LeaveRequestLogger {
  info(message: string, data?: Record<string, unknown>): void;
  error(message: string, data?: Record<string, unknown>): void;
}

export interface LeaveRequestDeps {
  db?: Firestore;
  now?: () => Date;
  logger?: LeaveRequestLogger;
  /** Test hook: awaited inside the transaction after the first reads, to line up a race. */
  afterReads?: () => Promise<void>;
}

const SERIES_ID_PATTERN = /^[A-Za-z0-9]{20}$/;

const internal = () => new HttpsError("internal", "Something went wrong. Try again.");
const notFound = () => new HttpsError("not-found", "Request not found.");
const fail = (reason: string, message: string) => new HttpsError("failed-precondition", message, { reason });

export function createLeaveRequestHandler(deps: LeaveRequestDeps = {}) {
  const logger: LeaveRequestLogger = deps.logger ?? functionsLogger;
  const nowFn = deps.now ?? (() => new Date());

  return async (request: CallableRequest<unknown>): Promise<LeaveRequestResult> => {
    const db = deps.db ?? getFirestore(adminApp());
    const uid = await requireStudent(request, db);
    const now = nowFn();

    const data = (typeof request.data === "object" && request.data !== null ? request.data : {}) as Record<string, unknown>;
    const seriesId = data["seriesId"];
    if (typeof seriesId !== "string" || !SERIES_ID_PATTERN.test(seriesId)) {
      throw new HttpsError("invalid-argument", "series-id-invalid", { reason: "series-id-invalid" });
    }
    const target = data["target"];
    let weekdays: Weekday[] | "all";
    let action: "leave" | "withdraw" | null = null;
    // "all-accepted" leaves every accepted day, "all-pending" withdraws every pending day (#45, ADR 0014 amendment).
    const bulkKind = target === "all-accepted" ? "accepted" : target === "all-pending" ? "pending" : null;
    if (target === "all" || bulkKind) weekdays = "all";
    else {
      const t = (typeof target === "object" && target !== null ? target : {}) as Record<string, unknown>;
      if (!isWeekday(t["weekday"])) throw new HttpsError("invalid-argument", "weekday-invalid", { reason: "weekday-invalid" });
      if (t["action"] !== "leave" && t["action"] !== "withdraw") {
        throw new HttpsError("invalid-argument", "action-invalid", { reason: "action-invalid" });
      }
      weekdays = [t["weekday"]];
      action = t["action"];
    }
    const requestId = requestIdOf(seriesId, uid);

    try {
      const { days, writes } = await db.runTransaction(async (tx) => {
        let list: Weekday[] | "all" = weekdays;
        if (bulkKind) {
          // Resolve the days of this kind from the request as read in this transaction. With none live, "all" lets the
          // guard check the series first, then refuse with nothing-to-end before any write.
          const snap = await tx.get(db.collection(COLLECTIONS.requests).doc(requestId));
          if (!snap.exists) throw notFound();
          const live = Object.entries((snap.data()?.["days"] ?? {}) as Record<string, { status?: string } | undefined>)
            .filter(([wd, d]) => isWeekday(wd) && d?.status === bulkKind)
            .map(([wd]) => wd as Weekday);
          if (live.length > 0) list = live;
        }
        const ctx = await loadSeatContext(tx, db, {
          kind: "exit",
          requestId,
          weekdays: list,
          now,
          afterReads: deps.afterReads,
          guard: ({ request: req, series }) => {
            if (!req) throw notFound();
            if (!series) {
              logger.error("leave-request: series missing for request", { seriesId });
              throw internal();
            }
            if (series.status !== "active") throw fail("series-not-active", "This series isn't active.");
            if (bulkKind && list === "all") throw fail("nothing-to-end", "There is nothing left to leave.");
            if (weekdays === "all") {
              const live = Object.values(req.days ?? {}).some((d) => d?.status === "accepted" || d?.status === "pending");
              if (!live) throw fail("nothing-to-end", "There is nothing left to leave.");
              return;
            }
            const day = req.days?.[weekdays[0] as Weekday];
            if (!day) throw fail("day-not-requested", "That day wasn't requested.");
            if (action === "leave" && !canTransition(day.status, "left")) throw fail("day-not-accepted", "You aren't riding that day.");
            if (action === "withdraw" && !canTransition(day.status, "withdrawn")) throw fail("day-not-pending", "That day isn't pending.");
          },
        });
        const outcome: LeaveRequestResult["days"] = {};
        for (const wd of ctx.exitDays) outcome[wd] = ctx.request.days[wd]?.status === "accepted" ? "left" : "withdrawn";
        let writes: number;
        try {
          writes = applySeatPlan(tx, db, planLeave(ctx));
        } catch (e) {
          if (e instanceof SeatRefusal) throw fail(e.reason, "That day can't be ended.");
          throw e;
        }
        return { days: outcome, writes };
      });
      logger.info("leave-request complete", { seriesId, days: Object.keys(days), writes });
      return { days };
    } catch (e) {
      if (e instanceof HttpsError) throw e;
      if (e instanceof SeatDataError || e instanceof RosterFullError || e instanceof SeatWriteLimitError) {
        logger.error("leave-request: internal", { name: e.name, message: e.message });
      } else {
        logger.error("leave-request: unexpected", { name: e instanceof Error ? e.name : "unknown" });
      }
      throw internal();
    }
  };
}

export const leaveRequest = onCall({ region: "us-west2" }, createLeaveRequestHandler());
