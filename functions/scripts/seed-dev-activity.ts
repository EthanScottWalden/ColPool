// Developer-run script: makes the emulator data "lived-in" so the export screen and the student screens can be
// tested in minutes. EMULATORS ONLY (same guard as seed-dev-accounts.ts). Lives outside src/, never deployed.
//
// What it does (details: DEVELOPMENT.md "Activity seed"):
// 1. Creates extra fake students through the real signUp callable and fills their profile and starting address.
// 2. HISTORY: replays about 9 weeks of series, requests and decisions in time order. It runs the real callable
//    handlers in this process (routePreview, postSeries, sendRequest, decideRequestDay, leaveRequest,
//    removeRiderDay, cancelSeries and the daily end job) with an injected clock set to the moment of each event.
//    Those handlers stamp their writes with the server's real time, so after each step the timestamps that step
//    just wrote are moved to the event's time (and nothing else is touched). Every doc is therefore exactly what
//    the callables write: seats, rosters, schedules, profile access and notifications included.
// 3. CURRENT: active series, requests and decisions at the real clock, same handlers.
// Safe to re-run: a series is identified by its host and its (unique) pickup spot text; a scenario whose series
// already exists is skipped as a whole. No Maps call: the fake straight-line routes stand in (meters, like the real ones).
import { initializeApp } from "firebase-admin/app";
import { getAuth, type Auth } from "firebase-admin/auth";
import { FieldValue, Timestamp, getFirestore, type Firestore } from "firebase-admin/firestore";
import type { CallableRequest } from "firebase-functions/v2/https";
import { createCancelSeriesHandler } from "../src/cancelSeries.ts";
import { createDecideRequestDayHandler } from "../src/decideRequestDay.ts";
import { createEndSeriesHandler } from "../src/endSeries.ts";
import { createLeaveRequestHandler } from "../src/leaveRequest.ts";
import { createPostSeriesHandler } from "../src/postSeries.ts";
import { createRemoveRiderDayHandler } from "../src/removeRiderDay.ts";
import { createRoutePreviewHandler } from "../src/routePreview.ts";
import { FakeRoutesClient } from "../src/routePreview/routesClient.ts";
import { createSendRequestHandler } from "../src/sendRequest.ts";
import { CAMPUS_POINT_IDS } from "../src/shared/schema/campusPoints.ts";
import { COLLECTIONS } from "../src/shared/schema/collections.ts";
import { GENDER_OPTIONS, INTEREST_OPTIONS, TRAIT_OPTIONS, YEAR_OPTIONS } from "../src/shared/schema/options.ts";
import type { SeriesInput } from "../src/shared/schema/series.ts";
import type { PacificDate } from "../src/shared/schema/types.ts";
import { WEEKDAYS, type Weekday } from "../src/shared/schema/weekday.ts";
import { PACIFIC_TZ, addDays, pacificDateOf, pacificInstant, weekdayOf } from "../src/shared/time/pacific.ts";
import { DEV_PASSWORD, ScriptError, callableSignUp, resolveTarget, type SignUpCall } from "./seed-dev-accounts.ts";

export interface ActivityStudent {
  key: string;
  email: string;
  /** First name given at sign-up. */
  firstName: string;
  lastName: string;
  /** If set, the profile is renamed to this after the history (export must show the current name). */
  renameTo?: string;
}

const student = (key: string, firstName: string, lastName: string, renameTo?: string): ActivityStudent => ({
  key,
  email: `dev.${key}@calbaptist.edu`,
  firstName,
  lastName,
  ...(renameTo ? { renameTo } : {}),
});

/** Made-up students. Accents, an apostrophe, a hyphen, a shared last name and a rename are on purpose (CSV checks). */
export const ACTIVITY_STUDENTS: readonly ActivityStudent[] = [
  student("avery", "Avery", "Nguyen"),
  student("brandon", "Brandon", "O'Connor"),
  student("chloe", "Chloe", "Bennett-Hayes"),
  student("jose", "José", "Núñez"),
  student("emma", "Emma", "Kowalski"),
  student("farah", "Farah", "Haddad"),
  student("gabriel", "Gabriel", "Santos"),
  student("hannah", "Hanna", "Park", "Hannah"),
  student("isaiah", "Isaiah", "Brooks"),
  student("jada", "Jada", "Whitfield"),
  student("zoe", "Zoë", "Whitfield"),
  student("luca", "Luca", "Moretti"),
];

const MAJORS = ["computer-science", "biology", "business-administration", "music", "kinesiology", "communication", "mathematics", "history", "criminal-justice", "english", "marketing", "education"];

function profileFor(i: number) {
  const pick = <T>(list: readonly T[], n: number, step: number): T[] => Array.from({ length: n }, (_, k) => list[(i * step + k * 5) % list.length] as T);
  return {
    age: 18 + (i % 7),
    gender: (GENDER_OPTIONS[i % GENDER_OPTIONS.length] as { id: string }).id,
    year: (YEAR_OPTIONS[i % YEAR_OPTIONS.length] as { id: string }).id,
    major: MAJORS[i % MAJORS.length] as string,
    interests: pick(INTEREST_OPTIONS, 3, 3).map((o) => o.id),
    traits: pick(TRAIT_OPTIONS, 2, 3).map((o) => o.id),
    aboutMe: `Made-up demo student number ${i + 1}. Commutes to campus a few days a week.`,
  };
}

function addressFor(key: string, i: number) {
  return {
    text: `${4100 + i * 37} Demo Lane, Riverside, CA 9250${(i % 7) + 1}, USA`,
    placeId: `demo-place-id-dev-${key}`,
    lat: Number((33.9 + (i % 6) * 0.011).toFixed(4)),
    lng: Number((-117.47 + (i % 5) * 0.012).toFixed(4)),
  };
}

// ---------------------------------------------------------------------------------------------------------------------
// Callables, run in this process with an injectable clock.

type Handler = (req: CallableRequest<unknown>) => Promise<unknown>;
export interface Clock {
  now: Date;
}
export interface Callables {
  routePreview: (req: CallableRequest<unknown>) => Promise<{ draftId: string }>;
  postSeries: (req: CallableRequest<unknown>) => Promise<{ seriesId: string }>;
  sendRequest: Handler;
  decideRequestDay: Handler;
  leaveRequest: Handler;
  removeRiderDay: Handler;
  cancelSeries: Handler;
  endSeries: () => Promise<unknown>;
}

const silent = { info() {}, error() {} };

/** The real handlers, bound to `db` and to `clock.now` (read at call time). */
export function inProcessCallables(db: Firestore, clock: Clock): Callables {
  const now = () => clock.now;
  return {
    routePreview: createRoutePreviewHandler({ db, now, logger: silent, routesClient: new FakeRoutesClient() }),
    postSeries: createPostSeriesHandler({ db, now, logger: silent }),
    sendRequest: createSendRequestHandler({ db, now, logger: silent }),
    decideRequestDay: createDecideRequestDayHandler({ db, now, logger: silent }),
    leaveRequest: createLeaveRequestHandler({ db, now, logger: silent }),
    removeRiderDay: createRemoveRiderDayHandler({ db, now, logger: silent }),
    cancelSeries: createCancelSeriesHandler({ db, now, logger: silent }),
    endSeries: createEndSeriesHandler({ db, now, logger: silent }),
  };
}

const asCaller = (uid: string, data: unknown): CallableRequest<unknown> =>
  ({ data, auth: { uid, token: {} as never, rawToken: "dev-seed" }, rawRequest: {} as never, acceptsStreaming: false }) as CallableRequest<unknown>;

// ---------------------------------------------------------------------------------------------------------------------
// Moving the timestamps a history step just wrote to the event's time.

const SERIES_STAMPS = ["postedAt", "cancelledAt", "endedAt"];
const DRAFT_STAMPS = ["reviewedAt", "createdAt", "updatedAt", "postedAt"];
const DAY_STAMPS = ["acceptedAt", "declinedAt", "withdrawnAt", "leftAt", "removedAt"];

/** What a step is allowed to re-time: stamp values (by doc path and field) and notification paths that existed before it. */
interface StampState {
  fields: Map<string, number>; // `${docPath}#${field}` -> millis
  notifications: Set<string>; // doc paths
}

async function readStamps(db: Firestore, seriesIds: readonly string[]): Promise<StampState> {
  const fields = new Map<string, number>();
  const note = (path: string, field: string, v: unknown) => {
    if (v instanceof Timestamp) fields.set(`${path}#${field}`, v.toMillis());
  };
  for (const id of seriesIds) {
    for (const [col, names] of [[COLLECTIONS.series, SERIES_STAMPS], [COLLECTIONS.seriesDrafts, DRAFT_STAMPS]] as const) {
      const snap = await db.collection(col).doc(id).get();
      for (const f of names) note(snap.ref.path, f, snap.data()?.[f]);
    }
    for (const doc of (await db.collection(COLLECTIONS.requests).where("seriesId", "==", id).get()).docs) {
      const data = doc.data();
      note(doc.ref.path, "createdAt", data["createdAt"]);
      for (const [wd, day] of Object.entries((data["days"] ?? {}) as Record<string, Record<string, unknown>>)) {
        for (const f of DAY_STAMPS) note(doc.ref.path, `days.${wd}.${f}`, day[f]);
      }
    }
  }
  const notifications = new Set((await db.collectionGroup("notifications").get()).docs.map((d) => d.ref.path));
  return { fields, notifications };
}

/**
 * Moves to `to` exactly the stamps and notifications this step wrote: a stamp that is new or whose value changed since
 * `before`, and a notification doc that did not exist before. Identified by path and value, never by a time window,
 * so nothing written by an earlier step, an earlier run or the current-activity part can be touched.
 */
async function retime(db: Firestore, seriesIds: readonly string[], before: StampState, to: Timestamp): Promise<void> {
  const after = await readStamps(db, seriesIds);
  const byDoc = new Map<string, Record<string, Timestamp>>();
  for (const [key, ms] of after.fields) {
    if (before.fields.get(key) === ms) continue;
    const [path, field] = key.split("#") as [string, string];
    byDoc.set(path, { ...(byDoc.get(path) ?? {}), [field]: to });
  }
  for (const [path, upd] of byDoc) await db.doc(path).update(upd);
  for (const path of after.notifications) if (!before.notifications.has(path)) await db.doc(path).update({ createdAt: to });
}

// ---------------------------------------------------------------------------------------------------------------------
// Plans

interface SeriesPlan {
  key: string;
  host: string;
  /** Unique across plans: it is how a re-run recognizes the series. */
  pickup: string;
  /** Offset of the pickup spot from the campus, so route distances differ. */
  lat: number;
  lng: number;
  weekdays: Weekday[];
  start: PacificDate;
  end: PacificDate;
  max: number;
  to: string;
  from: string;
  price: number;
  stop?: boolean;
}

interface Step {
  at: Date;
  scenario: string;
  run: () => Promise<void>;
  /** Retime every history series (the daily end job touches several). */
  all?: boolean;
}

export interface ActivitySummary {
  studentsCreated: string[];
  studentsExisting: string[];
  historySeries: { seeded: number; skipped: number };
  currentSeries: { seeded: number; skipped: number };
  steps: number;
}

export interface ActivityDeps {
  auth: Auth;
  db: Firestore;
  signUp: SignUpCall;
  /** The clock for "today". Default: the real time. */
  now?: () => Date;
  /** Callables to use; default `inProcessCallables`. */
  callables?: (db: Firestore, clock: Clock) => Callables;
  out?: (line: string) => void;
}

const minutesOf = (hhmm: string) => Number(hhmm.slice(0, 2)) * 60 + Number(hhmm.slice(3));
const hhmm = (min: number) => `${String(Math.floor(min / 60)).padStart(2, "0")}:${String(min % 60).padStart(2, "0")}`;

function pacificMinutes(d: Date): number {
  const parts = new Intl.DateTimeFormat("en-US", { timeZone: PACIFIC_TZ, hourCycle: "h23", hour: "2-digit", minute: "2-digit" }).formatToParts(d);
  const get = (t: string) => Number(parts.find((p) => p.type === t)?.value);
  return get("hour") * 60 + get("minute");
}

export async function seedDevActivity(deps: ActivityDeps): Promise<ActivitySummary> {
  const { auth, db } = deps;
  const out = deps.out ?? (() => {});
  const realNow = (deps.now ?? (() => new Date()))();
  const clock: Clock = { now: realNow };
  const c = (deps.callables ?? inProcessCallables)(db, clock);

  const today = pacificDateOf(realNow);
  const W0 = addDays(today, -WEEKDAYS.indexOf(weekdayOf(today)));
  /** The date of weekday `wd` in the week `n` weeks from this one (Monday-first). */
  const D = (n: number, wd: Weekday): PacificDate => addDays(W0, 7 * n + WEEKDAYS.indexOf(wd));
  const at = (date: PacificDate, time: string) => pacificInstant(date, time);
  const joinedAt = Timestamp.fromDate(at(D(-9, "mon"), "09:00"));

  // -- Students ---------------------------------------------------------------------------------------------------------
  const uid: Record<string, string> = {};
  const summary: ActivitySummary = {
    studentsCreated: [], studentsExisting: [], historySeries: { seeded: 0, skipped: 0 }, currentSeries: { seeded: 0, skipped: 0 }, steps: 0,
  };
  try {
    uid["devstudent"] = (await auth.getUserByEmail("dev.student@calbaptist.edu")).uid;
  } catch {
    throw new ScriptError("dev.student@calbaptist.edu does not exist. Run seed-dev-accounts.ts first.");
  }
  for (const [i, s] of ACTIVITY_STUDENTS.entries()) {
    let existing: string | undefined;
    try {
      existing = (await auth.getUserByEmail(s.email)).uid;
    } catch (e) {
      if ((e as { code?: string }).code !== "auth/user-not-found") throw e;
    }
    const id = existing ?? (await deps.signUp({ email: s.email, password: DEV_PASSWORD, firstName: s.firstName, lastName: s.lastName }));
    uid[s.key] = id;
    (existing ? summary.studentsExisting : summary.studentsCreated).push(s.email);
    if (!existing) {
      // The accounts "joined" before the history starts, so no trip predates its student.
      await db.collection(COLLECTIONS.users).doc(id).update({ createdAt: joinedAt });
      await db.collection(COLLECTIONS.consents).doc(id).update({ agreedAt: joinedAt });
    }
    // Same writes the app's profile edit and onboarding do. Only when missing, so a re-run changes nothing.
    const profileRef = db.collection(COLLECTIONS.profiles).doc(id);
    if ((await profileRef.get()).data()?.["age"] === undefined) await profileRef.update({ ...profileFor(i), updatedAt: joinedAt });
    const privateRef = db.collection(COLLECTIONS.privateDetails).doc(id);
    if (!(await privateRef.get()).exists) await privateRef.set({ startingAddress: addressFor(s.key, i), updatedAt: joinedAt });
  }

  // -- Series plumbing --------------------------------------------------------------------------------------------------
  const ids = new Map<string, string>(); // plan key -> series id
  const skipped = new Set<string>(); // plan keys already seeded
  const historyKeys: string[] = [];
  let campusRotation = 0;

  async function postPlan(p: SeriesPlan, history: boolean): Promise<void> {
    const hostUid = uid[p.host] as string;
    const mine = await db.collection(COLLECTIONS.series).where("hostId", "==", hostUid).get();
    const found = mine.docs.find((d) => (d.data() as { pickupSpot: { text: string } }).pickupSpot.text === p.pickup);
    if (found) {
      ids.set(p.key, found.id);
      skipped.add(p.key);
      summary[history ? "historySeries" : "currentSeries"].skipped++;
      return;
    }
    const campus = CAMPUS_POINT_IDS[campusRotation++ % CAMPUS_POINT_IDS.length] as string;
    const stops = p.stop ? [{ address: { text: `Demo Stop, ${p.pickup.length} Demo Way, Riverside, CA, USA`, placeId: `demo-place-id-stop-${p.key}`, lat: p.lat + 0.004, lng: p.lng + 0.004 }, minutes: 3 }] : [];
    const input: SeriesInput = {
      pickupSpot: { text: p.pickup, placeId: `demo-place-id-pickup-${p.key}`, lat: p.lat, lng: p.lng },
      startDate: p.start,
      endDate: p.end,
      priceDollars: p.price,
      vehicle: "Demo Sedan",
      maxRiders: p.max,
      weekdays: [...p.weekdays].sort((a, b) => WEEKDAYS.indexOf(a) - WEEKDAYS.indexOf(b)),
      days: Object.fromEntries(
        p.weekdays.map((wd) => [wd, { toCampus: { departTime: p.to, campusPointId: campus, stops }, fromCampus: { departTime: p.from, campusPointId: campus, stops: [] } }]),
      ),
    };
    const { draftId } = await c.routePreview(asCaller(hostUid, { series: input }));
    const posted = await c.postSeries(asCaller(hostUid, { draftId, series: input }));
    ids.set(p.key, posted.seriesId);
    summary[history ? "historySeries" : "currentSeries"].seeded++;
  }

  const rid = (planKey: string, rider: string) => `${ids.get(planKey)}_${uid[rider]}`;
  const sid = (planKey: string) => ({ seriesId: ids.get(planKey) });

  // Step builders. A step is a callable run as one student; `scenario` is the plan it belongs to.
  const hist: Step[] = [];
  const add = (scenario: string, when: Date, run: () => Promise<void>, all = false) => hist.push({ at: when, scenario, run, all });
  const plans: SeriesPlan[] = [];
  function plan(p: SeriesPlan, history = true): SeriesPlan {
    plans.push(p);
    if (history) historyKeys.push(p.key);
    return p;
  }
  const postAt = (p: SeriesPlan) => add(p.key, at(addDays(p.start, -3), "10:00"), () => postPlan(p, true));
  const endAt = (p: SeriesPlan) => add(p.key, at(addDays(p.end, 1), "00:05"), async () => void (await c.endSeries()), true);
  /** Rider sends one request, then the host decides each weekday. Defaults: request two days and decide one day before the start. */
  function ride(p: SeriesPlan, rider: string, wds: Weekday[], o: { reqAt?: Date; decAt?: Date; decide?: Partial<Record<Weekday, "accept" | "decline">> } = {}) {
    const reqAt = o.reqAt ?? at(addDays(p.start, -2), "12:00");
    const decAt = o.decAt ?? at(addDays(p.start, -1), "18:00");
    add(p.key, reqAt, async () => void (await c.sendRequest(asCaller(uid[rider] as string, { ...sid(p.key), weekdays: wds }))));
    for (const wd of wds) {
      const d = o.decide ? o.decide[wd] : "accept";
      if (d) add(p.key, decAt, async () => void (await c.decideRequestDay(asCaller(uid[p.host] as string, { requestId: rid(p.key, rider), weekday: wd, decision: d }))));
    }
  }
  const cancelAt = (p: SeriesPlan, when: Date) => add(p.key, when, async () => void (await c.cancelSeries(asCaller(uid[p.host] as string, sid(p.key)))));

  // -- HISTORY ----------------------------------------------------------------------------------------------------------
  const P = (key: string, host: string, pickup: string, lat: number, lng: number, weekdays: Weekday[], start: PacificDate, end: PacificDate, max: number, to = "07:30", from = "15:30", stop = false): SeriesPlan =>
    plan({ key, host, pickup, lat, lng, weekdays, start, end, max, to, from, price: 4 + (plans.length % 4), stop });

  // Departures are 07:30 unless noted. Weeks are relative: D(-8, "mon") is the Monday 8 weeks before this week.
  const h1 = P("h1", "avery", "Demo Pickup 01, Magnolia Ave & Demo St, Riverside, CA", 33.953, -117.396, ["mon", "wed", "fri"], D(-8, "mon"), D(-5, "fri"), 3);
  const h2 = P("h2", "brandon", 'Demo "Lancer Lot", 4200 Demo Blvd, Riverside, CA', 33.905, -117.45, ["tue", "thu"], D(-7, "mon"), D(-4, "fri"), 2, "07:30", "15:30", true);
  const h3 = P("h3", "chloe", "Demo Pickup 03, Arlington Ave & Demo Rd, Riverside, CA", 33.94, -117.37, ["mon", "thu"], D(-6, "mon"), D(-2, "fri"), 3, "08:30", "16:30");
  const h4 = P("h4", "jose", "Demo Pickup 04, Van Buren Blvd & Demo Ct, Riverside, CA", 33.9, -117.5, ["wed", "fri"], D(-5, "mon"), D(-2, "wed"), 3);
  const h5 = P("h5", "emma", "Demo Pickup 05, Central Ave & Demo Pl, Riverside, CA", 33.97, -117.34, ["mon", "wed"], D(-4, "mon"), D(3, "fri"), 3);
  const h6 = P("h6", "farah", "Demo Pickup 06, La Sierra Ave & Demo Way, Riverside, CA", 33.915, -117.49, ["tue", "fri"], D(-4, "mon"), D(-1, "fri"), 2);
  const h7 = P("h7", "hannah", "Demo Pickup 07, Mission Inn Ave & Demo Ln, Riverside, CA", 33.98, -117.37, ["fri"], D(-3, "mon"), D(-1, "fri"), 2);
  const h8 = P("h8", "hannah", "Demo Pickup 08, Chicago Ave & Demo Cir, Riverside, CA", 33.96, -117.355, ["tue", "thu"], D(-6, "mon"), D(-3, "fri"), 2);
  const h9 = P("h9", "farah", "Demo Pickup 09, Alessandro Blvd & Demo Trl, Riverside, CA", 33.93, -117.33, ["sat", "sun"], D(-6, "sat"), D(-3, "sun"), 3, "09:00", "13:00");
  const h10 = P("h10", "luca", "Demo Pickup 10, Iowa Ave & Demo Dr, Riverside, CA", 33.975, -117.345, ["mon", "wed"], D(-3, "mon"), D(-1, "fri"), 2);
  // Z1 runs today: the departure is a few hours after "now" (22:45 at the latest), so today's trip is still ahead (ADR 0018).
  const zTo = hhmm(Math.min(Math.ceil((pacificMinutes(realNow) + 90) / 15) * 15, minutesOf("22:45")));
  const z1 = P("z1", "zoe", "Demo Pickup 11, Sycamore Canyon Rd & Demo St, Riverside, CA", 33.91, -117.33, [weekdayOf(today)], addDays(today, -14), addDays(today, 14), 2, zTo, "23:55");

  for (const p of [h1, h2, h3, h4, h5, h6, h7, h8, h9, h10, z1]) postAt(p);

  // H1: three weekdays, several riders. Gabriel is accepted 10 minutes AFTER that Friday's departure (same-day race).
  ride(h1, "brandon", ["mon", "wed", "fri"]);
  ride(h1, "chloe", ["wed"]);
  ride(h1, "isaiah", ["mon"]);
  ride(h1, "gabriel", ["fri"], { reqAt: at(D(-6, "thu"), "12:00"), decAt: at(D(-6, "fri"), "07:40") });
  // H2: crosses the daylight-saving change (2026-11-01 when "today" is early December 2026). Emma is accepted partway.
  ride(h2, "jose", ["tue", "thu"]);
  ride(h2, "emma", ["tue"], { reqAt: at(D(-6, "wed"), "12:00"), decAt: at(D(-6, "wed"), "12:30") });
  // H3: cancelled the morning of a trip, before its 08:30 departure.
  ride(h3, "farah", ["mon", "thu"]);
  ride(h3, "gabriel", ["mon"]);
  ride(h3, "hannah", ["mon"], { decide: {} }); // stays pending; closed by the cancel (or the conflict rule once Hannah rides H5)
  cancelAt(h3, at(D(-4, "mon"), "07:50"));
  // H4: ends on a Wednesday (nothing after). Isaiah leaves Fridays, Jada is removed from Wednesdays, Emma is declined.
  ride(h4, "isaiah", ["wed", "fri"]);
  ride(h4, "jada", ["wed"]);
  ride(h4, "emma", ["fri"], { decide: { fri: "decline" } });
  add(h4.key, at(D(-3, "mon"), "09:00"), async () => void (await c.removeRiderDay(asCaller(uid["jose"] as string, { requestId: rid(h4.key, "jada"), weekday: "wed" }))));
  add(h4.key, at(D(-3, "tue"), "09:00"), async () => void (await c.leaveRequest(asCaller(uid["isaiah"] as string, { ...sid(h4.key), target: { weekday: "fri", action: "leave" } }))));
  // H5: still running. Gabriel and Hannah ride; Jada's request stays pending. Emma also rides H2 on Tuesdays (Host and Rider rows).
  ride(h5, "gabriel", ["wed"]);
  ride(h5, "hannah", ["mon"]);
  ride(h5, "jada", ["wed"], { reqAt: at(D(-3, "tue"), "12:00"), decide: {} });
  // H6: nobody accepted, so Farah's host trips don't count. Gabriel is declined; Isaiah's request is closed when the series ends.
  ride(h6, "gabriel", ["tue"], { decide: { tue: "decline" } });
  ride(h6, "isaiah", ["tue"], { decide: {} });
  // H7: Jada and Chloe on Fridays.
  ride(h7, "jada", ["fri"]);
  ride(h7, "chloe", ["fri"]);
  // H8: cancelled at 07:50, after Tuesday's 07:30 departure: that Tuesday still counts.
  ride(h8, "isaiah", ["tue"]);
  cancelAt(h8, at(D(-5, "tue"), "07:50"));
  // H9: Saturday and Sunday trips (Monday-to-Sunday week boundary), crossing the daylight-saving change.
  ride(h9, "gabriel", ["sat", "sun"]);
  ride(h9, "chloe", ["sun"]);
  // H10: accepted rider, then cancelled the evening before the first trip: no trips at all.
  ride(h10, "chloe", ["wed"]);
  cancelAt(h10, at(addDays(h10.start, -1), "20:00"));
  // Z1: running today, one accepted rider.
  ride(z1, "luca", [weekdayOf(today)]);
  // The daily end job (12:05 AM) after each series that ends in the past.
  for (const p of [h1, h2, h4, h6, h7, h9]) endAt(p);

  hist.sort((a, b) => a.at.getTime() - b.at.getTime()); // stable: dependent steps share a time and keep their order
  for (const s of hist) {
    if (skipped.has(s.scenario)) continue;
    clock.now = s.at;
    // Every event must be in the past of the real clock (the future departure of Z1 is not an event).
    if (s.at.getTime() >= Date.now()) throw new ScriptError(`History event ${s.scenario} at ${s.at.toISOString()} is not earlier than the real clock; "today" must not be in the real future.`);
    const scope = (): string[] => (s.all ? historyKeys.map((k) => ids.get(k)).filter((x): x is string => !!x) : [ids.get(s.scenario)].filter((x): x is string => !!x));
    const before = await readStamps(db, scope());
    try {
      await s.run();
    } catch (e) {
      const err = e as { code?: string; message?: string; details?: unknown };
      throw new ScriptError(`History step failed (${s.scenario} at ${s.at.toISOString()}): ${err.code ?? ""} ${err.message ?? e}`);
    }
    // The post step of an already-seeded scenario only discovers it: nothing was written, so nothing is re-timed.
    if (skipped.has(s.scenario)) continue;
    await retime(db, scope(), before, Timestamp.fromDate(s.at));
    summary.steps++;
  }

  // A student who renamed after the trips: the export shows the current name. Only if still the sign-up name.
  for (const s of ACTIVITY_STUDENTS) {
    if (!s.renameTo) continue;
    const ref = db.collection(COLLECTIONS.profiles).doc(uid[s.key] as string);
    if ((await ref.get()).data()?.["firstName"] === s.firstName) await ref.update({ firstName: s.renameTo, updatedAt: FieldValue.serverTimestamp() });
  }

  // -- CURRENT ACTIVITY (real clock) -----------------------------------------------------------------------------------
  clock.now = realNow;
  const start = addDays(today, 1);
  const end = addDays(today, 50);
  const cur = (key: string, host: string, pickup: string, lat: number, lng: number, weekdays: Weekday[], max: number, to: string, from: string) =>
    plan({ key, host, pickup, lat, lng, weekdays, start, end, max, to, from, price: 5 }, false);
  const c1 = cur("c1", "avery", "Demo Pickup 21, Magnolia Ave & Sample St, Riverside, CA", 33.935, -117.41, ["mon", "wed", "fri"], 3, "08:00", "16:00");
  const c2 = cur("c2", "brandon", "Demo Pickup 22, University Ave & Sample Rd, Riverside, CA", 33.925, -117.44, ["tue", "thu"], 2, "08:00", "15:00"); // full
  const c3 = cur("c3", "chloe", "Demo Pickup 23, Third St & Sample Ct, Riverside, CA", 33.945, -117.415, ["fri"], 3, "09:00", "14:00");
  const c4 = cur("c4", "gabriel", "Demo Pickup 24, Palm Ave & Sample Way, Riverside, CA", 33.92, -117.405, ["mon", "fri"], 4, "08:30", "15:30");
  const sd = cur("sd", "devstudent", "Demo Pickup 25, Olivewood Ave & Sample Pl, Riverside, CA", 33.93, -117.43, ["tue", "thu"], 3, "08:15", "15:15");
  const cs: Step[] = [];
  const addC = (scenario: string, run: () => Promise<void>) => cs.push({ at: realNow, scenario, run });
  const rideNow = (p: SeriesPlan, rider: string, wds: Weekday[], decide: Partial<Record<Weekday, "accept" | "decline">>) => {
    addC(p.key, async () => void (await c.sendRequest(asCaller(uid[rider] as string, { ...sid(p.key), weekdays: wds }))));
    for (const [wd, d] of Object.entries(decide)) {
      addC(p.key, async () => void (await c.decideRequestDay(asCaller(uid[p.host] as string, { requestId: rid(p.key, rider), weekday: wd, decision: d }))));
    }
  };
  for (const p of [c1, c2, c3, c4, sd]) addC(p.key, () => postPlan(p, false));
  // dev.student rides C1 on Monday and Wednesday (Friday declined) and has a pending request on C3.
  rideNow(c1, "devstudent", ["mon", "wed", "fri"], { mon: "accept", wed: "accept", fri: "decline" });
  rideNow(c3, "devstudent", ["fri"], {});
  // C2 is full: two riders on both days.
  rideNow(c2, "chloe", ["tue", "thu"], { tue: "accept", thu: "accept" });
  rideNow(c2, "jose", ["tue", "thu"], { tue: "accept", thu: "accept" });
  // dev.student hosts SD: Farah accepted, Emma pending.
  rideNow(sd, "farah", ["tue", "thu"], { tue: "accept", thu: "accept" });
  rideNow(sd, "emma", ["tue", "thu"], {});
  for (const s of cs) {
    if (skipped.has(s.scenario)) continue;
    try {
      await s.run();
    } catch (e) {
      const err = e as { code?: string; message?: string };
      throw new ScriptError(`Current-activity step failed (${s.scenario}): ${err.code ?? ""} ${err.message ?? e}`);
    }
    summary.steps++;
  }
  out(`Activity seed: ${summary.studentsCreated.length} students created, ${summary.studentsExisting.length} already there; history series ${summary.historySeries.seeded} seeded, ${summary.historySeries.skipped} skipped; current series ${summary.currentSeries.seeded} seeded, ${summary.currentSeries.skipped} skipped.`);
  return summary;
}

export interface CliDeps {
  env: Record<string, string | undefined>;
  out: (line: string) => void;
  err: (line: string) => void;
  auth?: Auth;
  db?: Firestore;
  signUp?: SignUpCall;
  now?: () => Date;
}

/** Returns the process exit code. */
export async function main(argv: readonly string[], deps: CliDeps): Promise<number> {
  try {
    if (argv.length > 0) throw new ScriptError(`Unknown argument: ${argv[0]}`);
    const { projectId } = resolveTarget(deps.env);
    const app = deps.auth && deps.db ? undefined : initializeApp({ projectId }, `seed-dev-activity-${Date.now()}`);
    const auth = deps.auth ?? getAuth(app);
    const db = deps.db ?? getFirestore(app!);
    const signUp = deps.signUp ?? callableSignUp(projectId, deps.env["FUNCTIONS_EMULATOR_HOST"] ?? "127.0.0.1:5001");
    await seedDevActivity({ auth, db, signUp, ...(deps.now ? { now: deps.now } : {}), out: deps.out });
    deps.out(`Extra students (same demo password as above): ${ACTIVITY_STUDENTS.map((s) => s.email).join(", ")}`);
    return 0;
  } catch (e) {
    deps.err(`Error: ${(e as Error).message}`);
    return 1;
  }
}

if (import.meta.main) {
  process.exit(await main(process.argv.slice(2), { env: process.env, out: (l) => console.log(l), err: (l) => console.error(l) }));
}
