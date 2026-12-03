import { HttpsError, onCall, type CallableRequest } from "firebase-functions/v2/https";
import * as functionsLogger from "firebase-functions/logger";
import { getFirestore, type DocumentReference, type Firestore } from "firebase-admin/firestore";
import { adminApp } from "./admin.ts";
import { INSTITUTION_CLAIM } from "./shared/auth/reasons.ts";
import { COLLECTIONS } from "./shared/schema/collections.ts";
import type { RequestDoc } from "./shared/schema/request.ts";
import type { SeriesDoc } from "./shared/schema/series.ts";
import type { PacificDate } from "./shared/schema/types.ts";
import { countSeriesTrips, type CountedTrip } from "./shared/trips/index.ts";
import { pacificDateOf, weekdayOf } from "./shared/time/index.ts";

// Callable `exportTrips` (#32, ADR 0018, US-17): institution accounts only. Builds the
// "scheduled trips, not verified" CSV from stored records through the trip-counting module
// (ADR 0017). No Maps call (RC-28). Never reads or outputs a starting address (RC-05).
// Logs: counts only, never names or emails. All `reason` strings are PROVISIONAL, as in ADR 0010.

export interface ExportSummary {
  rows: number;
  students: number;
  riderTrips: number;
  passengerMiles: number;
  vehicleMiles: number;
}
export interface ExportTripsResult {
  csv: string;
  fileName: string;
  summary: ExportSummary;
}

export interface ExportLogger {
  info(message: string, data?: Record<string, unknown>): void;
  error(message: string, data?: Record<string, unknown>): void;
}
export interface ExportTripsDeps {
  db?: Firestore;
  now?: () => Date;
  logger?: ExportLogger;
}

export const EXPORT_REASONS = {
  institutionOnly: "institution-only",
  dateInvalid: "date-invalid",
  startAfterEnd: "range-start-after-end",
  endAfterToday: "range-end-after-today",
} as const;

export const CSV_HEADERS = [
  "Student name", "Email", "Role", "Host name", "Pickup spot", "Trip dates", "Round trips", "Estimated miles", "Mile type",
] as const;

const METERS_PER_MILE = 1609.344;
const BOM = "﻿";
const CRLF = "\r\n";
const DATE_SHAPE = /^\d{4}-\d{2}-\d{2}$/;
const WEEKDAY_LABEL: Record<string, string> = { mon: "Mon", tue: "Tue", wed: "Wed", thu: "Thu", fri: "Fri", sat: "Sat", sun: "Sun" };
const FORMULA_START = new Set(["=", "+", "-", "@", "\t", "\r"]);
const CONTROL_CHARS = new RegExp("[\\x00-\\x1f\\x7f-\\x9f\\u2028\\u2029]", "g");
const GET_ALL_BATCH = 300;
const REQUEST_LOAD_BATCH = 20;

/** One quoted CSV field: formula-hardened, control characters replaced by a space, quotes doubled. */
export function csvField(value: string): string {
  // Prefix ' when the raw value starts with a trigger, or when the value starts with one after
  // control characters become spaces and leading spaces are skipped (e.g. "\n=1+1").
  const cleaned = value.replace(CONTROL_CHARS, " ");
  const firstVisible = cleaned.trimStart()[0];
  const formulaLike =
    (value.length > 0 && FORMULA_START.has(value[0] as string)) ||
    (firstVisible !== undefined && FORMULA_START.has(firstVisible));
  const v = formulaLike ? `'${cleaned}` : cleaned;
  return `"${v.replace(/"/g, '""')}"`;
}

const csvLine = (fields: readonly string[]): string => fields.map(csvField).join(",");

function parseDateInput(value: unknown): PacificDate {
  const bad = () => new HttpsError("invalid-argument", "Enter dates as YYYY-MM-DD.", { reason: EXPORT_REASONS.dateInvalid });
  if (typeof value !== "string" || !DATE_SHAPE.test(value)) throw bad();
  try {
    weekdayOf(value); // throws on a date that does not exist
  } catch {
    throw bad();
  }
  return value;
}

/** `2026-11-03` to `11/03/2026`. */
const longDate = (d: PacificDate): string => `${d.slice(5, 7)}/${d.slice(8, 10)}/${d.slice(0, 4)}`;
/** `Mon 11/3`. */
const tripLabel = (t: CountedTrip): string => `${WEEKDAY_LABEL[t.weekday]} ${Number(t.date.slice(5, 7))}/${Number(t.date.slice(8, 10))}`;
const tenthsOfMiles = (meters: number): number => Math.round((meters / METERS_PER_MILE) * 10);

interface Row {
  weekStart: PacificDate;
  uid: string;
  seriesId: string;
  role: "Host" | "Rider";
  trips: CountedTrip[];
  tenths: number;
}

const cmp = (a: string, b: string): number => (a < b ? -1 : a > b ? 1 : 0);
const collator = new Intl.Collator("en-US", { sensitivity: "base" });

async function getAllIn(db: Firestore, refs: DocumentReference[]) {
  const out = new Map<string, FirebaseFirestore.DocumentData | undefined>();
  for (let i = 0; i < refs.length; i += GET_ALL_BATCH) {
    const snaps = await db.getAll(...refs.slice(i, i + GET_ALL_BATCH));
    for (const s of snaps) out.set(s.id, s.data());
  }
  return out;
}

export function createExportTripsHandler(deps: ExportTripsDeps = {}) {
  const logger: ExportLogger = deps.logger ?? functionsLogger;
  const nowFn = deps.now ?? (() => new Date());

  return async (request: CallableRequest<unknown>): Promise<ExportTripsResult> => {
    const auth = request.auth;
    if (!auth) throw new HttpsError("unauthenticated", "Sign in first.");
    // The claim counts when present with any value, as in requireStudent (fails closed for students).
    if (!(INSTITUTION_CLAIM in auth.token)) {
      throw new HttpsError("permission-denied", "This account can't use this feature.", { reason: EXPORT_REASONS.institutionOnly });
    }
    const data = (typeof request.data === "object" && request.data !== null ? request.data : {}) as Record<string, unknown>;
    const from = parseDateInput(data["from"]);
    const to = parseDateInput(data["to"]);
    if (from > to) throw new HttpsError("invalid-argument", "The start date is after the end date.", { reason: EXPORT_REASONS.startAfterEnd });
    if (to > pacificDateOf(nowFn())) {
      throw new HttpsError("invalid-argument", "The end date can't be after today.", { reason: EXPORT_REASONS.endAfterToday });
    }

    const db = deps.db ?? getFirestore(adminApp());
    try {
      // One inequality field, so no composite index; the end date is filtered here.
      const seriesSnap = await db.collection(COLLECTIONS.series).where("startDate", "<=", to).get();
      const seriesDocs = seriesSnap.docs.filter((d) => (d.data() as SeriesDoc).endDate >= from);

      const rows: Row[] = [];
      const seriesById = new Map<string, SeriesDoc>();
      for (let i = 0; i < seriesDocs.length; i += REQUEST_LOAD_BATCH) {
        const batch = seriesDocs.slice(i, i + REQUEST_LOAD_BATCH);
        const loaded = await Promise.all(
          batch.map((s) => db.collection(COLLECTIONS.requests).where("seriesId", "==", s.id).get()),
        );
        batch.forEach((s, j) => {
          const series = s.data() as SeriesDoc;
          seriesById.set(s.id, series);
          const requests = (loaded[j] as FirebaseFirestore.QuerySnapshot).docs.map((r) => r.data() as RequestDoc);
          const counted = countSeriesTrips({ seriesId: s.id, series, requests, range: { from, to } });
          const weeks = new Map<PacificDate, CountedTrip[]>();
          for (const t of counted.trips) weeks.set(t.weekStart, [...(weeks.get(t.weekStart) ?? []), t]);
          for (const [weekStart, trips] of weeks) {
            rows.push({ weekStart, uid: series.hostId, seriesId: s.id, role: "Host", trips, tenths: tenthsOfMiles(trips.reduce((a, t) => a + t.roundTripMeters, 0)) });
            const riders = [...new Set(trips.flatMap((t) => t.riderIds))];
            for (const riderId of riders) {
              const mine = trips.filter((t) => t.riderIds.includes(riderId));
              rows.push({ weekStart, uid: riderId, seriesId: s.id, role: "Rider", trips: mine, tenths: tenthsOfMiles(mine.reduce((a, t) => a + t.roundTripMeters, 0)) });
            }
          }
        });
      }

      const uids = [...new Set(rows.map((r) => r.uid))];
      const profiles = await getAllIn(db, uids.map((u) => db.collection(COLLECTIONS.profiles).doc(u)));
      const users = await getAllIn(db, uids.map((u) => db.collection(COLLECTIONS.users).doc(u)));
      const nameOf = (uid: string) => {
        const p = profiles.get(uid);
        return { first: String(p?.["firstName"] ?? ""), last: String(p?.["lastName"] ?? "") };
      };
      const fullName = (uid: string) => {
        const n = nameOf(uid);
        return `${n.first} ${n.last}`.trim();
      };

      rows.sort(
        (a, b) =>
          cmp(a.weekStart, b.weekStart) ||
          collator.compare(nameOf(a.uid).last, nameOf(b.uid).last) ||
          collator.compare(nameOf(a.uid).first, nameOf(b.uid).first) ||
          cmp(a.uid, b.uid) ||
          cmp(a.seriesId, b.seriesId) ||
          cmp(a.role, b.role),
      );

      let riderTrips = 0;
      let passengerTenths = 0;
      let vehicleTenths = 0;
      const lines: string[] = [
        csvLine([`ColPool export: scheduled trips, not verified trips. ${longDate(from)} to ${longDate(to)} (Pacific)`]),
        csvLine(CSV_HEADERS),
      ];
      for (const r of rows) {
        const series = seriesById.get(r.seriesId) as SeriesDoc;
        if (r.role === "Rider") {
          riderTrips += r.trips.length;
          passengerTenths += r.tenths;
        } else {
          vehicleTenths += r.tenths;
        }
        lines.push(
          csvLine([
            fullName(r.uid),
            String(users.get(r.uid)?.["email"] ?? ""),
            r.role,
            fullName(series.hostId),
            series.pickupSpot.text,
            r.trips.map(tripLabel).join("; "),
            String(r.trips.length),
            (r.tenths / 10).toFixed(1),
            r.role === "Rider" ? "Passenger miles" : "Vehicle miles",
          ]),
        );
      }

      const summary: ExportSummary = {
        rows: rows.length,
        students: uids.length,
        riderTrips,
        passengerMiles: passengerTenths / 10,
        vehicleMiles: vehicleTenths / 10,
      };
      logger.info("export-trips complete", { series: seriesDocs.length, rows: summary.rows, students: summary.students });
      return { csv: BOM + lines.join(CRLF) + CRLF, fileName: `colpool_export_${from}_${to}.csv`, summary };
    } catch (e) {
      if (e instanceof HttpsError) throw e;
      logger.error("export-trips failed", { name: e instanceof Error ? e.name : "unknown" });
      throw new HttpsError("internal", "Couldn't do that. Try again.");
    }
  };
}

export const exportTrips = onCall({ region: "us-west2" }, createExportTripsHandler());
