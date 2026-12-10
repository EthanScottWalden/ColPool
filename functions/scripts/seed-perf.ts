// Developer-run script (#50, ADR 0020): fills the EMULATORS with an MVP-scale dataset for the performance check.
// Same guard as seed-dev-accounts.ts (emulator hosts on this machine, demo- project). Lives outside src/, never deployed.
//
// Default size (scale 1): 1,000 fake students (perf.NNNN@calbaptist.edu), 200 active series from 200 different hosts
// (3 to 5 weekdays each), 100 ended or cancelled series, about 600 pending requests, and for dev.student: 100 request
// notifications (riders asking for a series dev.student hosts), 3 accepted commitments and 20 requested series.
// Built through the real handlers with a fake straight-line route, like seed-dev-activity.ts. No Maps call.
// Re-running skips what exists (a series is recognized by its host and pickup spot; a request by its id).
// Usage: node scripts/seed-perf.ts [--scale 0.05]   (a small scale is for a quick smoke test)
import { initializeApp } from "firebase-admin/app";
import { getAuth, type Auth } from "firebase-admin/auth";
import { Timestamp, getFirestore, type Firestore } from "firebase-admin/firestore";
import type { CallableRequest } from "firebase-functions/v2/https";
import { CAMPUS_POINT_IDS } from "../src/shared/schema/campusPoints.ts";
import { COLLECTIONS } from "../src/shared/schema/collections.ts";
import { GENDER_OPTIONS, INTEREST_OPTIONS, TRAIT_OPTIONS, YEAR_OPTIONS } from "../src/shared/schema/options.ts";
import { requestId } from "../src/shared/schema/request.ts";
import type { SeriesInput } from "../src/shared/schema/series.ts";
import { WEEKDAYS, type Weekday } from "../src/shared/schema/weekday.ts";
import { addDays, pacificDateOf } from "../src/shared/time/pacific.ts";
import { DEV_PASSWORD, ScriptError, callableSignUp, resolveTarget, type SignUpCall } from "./seed-dev-accounts.ts";
import { inProcessCallables, type Callables, type Clock } from "./seed-dev-activity.ts";

const WEEK = WEEKDAYS.slice(0, 5) as Weekday[]; // Monday to Friday
export const DEV_EMAIL = "dev.student@calbaptist.edu";
/** The pickup spot of the series dev.student hosts for the notification riders. */
export const DEV_SERIES_PICKUP = "Perf Pickup DevStudent, Sample Rd, Riverside, CA";
export const perfEmail = (i: number): string => `perf.${String(i).padStart(4, "0")}@calbaptist.edu`;

export interface PerfCounts {
  students: number;
  /** Active series, one per host: students 0..active-1. */
  active: number;
  /** Ended or cancelled series, one per host: the next students. */
  ended: number;
  /** Riders with one pending request each on an active series: the next students. */
  requests: number;
  /** Riders who send dev.student's series a request in the seed (a subset of the request riders). */
  notifications: number;
  /** Riders kept untouched for perf-notify.ts: the last students. */
  spare: number;
  /** Series dev.student asks to ride, and how many of those the host accepts. */
  devRequested: number;
  devAccepted: number;
}

/** Sizes for a scale (1 = the full dataset of ADR 0020). */
export function perfCounts(scale: number): PerfCounts {
  if (!(scale > 0 && scale <= 1)) throw new ScriptError("--scale must be above 0 and at most 1.");
  const n = (full: number, min: number) => Math.max(min, Math.round(full * scale));
  const active = n(200, 6);
  const ended = n(100, 2);
  const requests = n(600, 6);
  const spare = n(100, 3);
  return {
    students: active + ended + requests + spare,
    active,
    ended,
    requests,
    notifications: Math.min(n(100, 3), requests),
    spare,
    devRequested: Math.min(n(20, 4), active),
    devAccepted: Math.min(3, active),
  };
}

function profileFor(i: number) {
  const pick = <T>(list: readonly T[], n: number, step: number): T[] => Array.from({ length: n }, (_, k) => list[(i * step + k * 5) % list.length] as T);
  const majors = ["computer-science", "biology", "business-administration", "music", "kinesiology", "communication", "mathematics", "history"];
  return {
    age: 18 + (i % 7),
    gender: (GENDER_OPTIONS[i % GENDER_OPTIONS.length] as { id: string }).id,
    year: (YEAR_OPTIONS[i % YEAR_OPTIONS.length] as { id: string }).id,
    major: majors[i % majors.length] as string,
    interests: pick(INTEREST_OPTIONS, 3, 3).map((o) => o.id),
    traits: pick(TRAIT_OPTIONS, 2, 3).map((o) => o.id),
    aboutMe: `Made-up perf student number ${i}. Commutes to campus a few days a week.`,
  };
}

/** Three to five consecutive weekdays (Monday to Friday, wrapping), rotating with the host number. */
export function perfWeekdays(host: number): Weekday[] {
  const size = 3 + (host % 3);
  const set = new Set(Array.from({ length: size }, (_, k) => WEEK[(host + k) % 5] as Weekday));
  return WEEK.filter((w) => set.has(w));
}

interface Plan {
  host: string; // uid
  pickup: string;
  lat: number;
  lng: number;
  weekdays: Weekday[];
  to: string;
  from: string;
}

const asCaller = (uid: string, data: unknown): CallableRequest<unknown> =>
  ({ data, auth: { uid, token: {} as never, rawToken: "perf-seed" }, rawRequest: {} as never, acceptsStreaming: false }) as CallableRequest<unknown>;

/** Runs `fn` over `items` with at most `limit` at a time. */
async function pool<T>(items: readonly T[], limit: number, fn: (item: T, index: number) => Promise<void>): Promise<void> {
  let next = 0;
  await Promise.all(
    Array.from({ length: Math.min(limit, items.length) }, async () => {
      while (next < items.length) {
        const i = next++;
        await fn(items[i] as T, i);
      }
    }),
  );
}

export interface PerfSummary extends PerfCounts {
  studentsCreated: number;
  seriesPosted: number;
  seriesCancelled: number;
  seriesEnded: number;
  requestsSent: number;
  devNotifications: number;
}

export interface PerfDeps {
  auth: Auth;
  db: Firestore;
  signUp: SignUpCall;
  now?: () => Date;
  callables?: (db: Firestore, clock: Clock) => Callables;
  out?: (line: string) => void;
}

export async function seedPerf(deps: PerfDeps, opts: { scale?: number } = {}): Promise<PerfSummary> {
  const { auth, db } = deps;
  const out = deps.out ?? (() => {});
  const counts = perfCounts(opts.scale ?? 1);
  const realNow = (deps.now ?? (() => new Date()))();
  const clock: Clock = { now: realNow };
  const c = (deps.callables ?? inProcessCallables)(db, clock);
  const today = pacificDateOf(realNow);
  const summary: PerfSummary = { ...counts, studentsCreated: 0, seriesPosted: 0, seriesCancelled: 0, seriesEnded: 0, requestsSent: 0, devNotifications: 0 };

  let devUid: string;
  try {
    devUid = (await auth.getUserByEmail(DEV_EMAIL)).uid;
  } catch {
    throw new ScriptError(`${DEV_EMAIL} does not exist. Run seed-dev-accounts.ts first.`);
  }

  // -- Students (sign-up is the real callable; a few at a time) ---------------------------------------------------------
  const uids: string[] = new Array(counts.students);
  await pool(Array.from({ length: counts.students }, (_, i) => i), 8, async (i) => {
    const email = perfEmail(i);
    let existing: string | undefined;
    try {
      existing = (await auth.getUserByEmail(email)).uid;
    } catch (e) {
      if ((e as { code?: string }).code !== "auth/user-not-found") throw e;
    }
    const uid = existing ?? (await deps.signUp({ email, password: DEV_PASSWORD, firstName: "Perf", lastName: `S${String(i).padStart(4, "0")}` }));
    uids[i] = uid;
    if (!existing) summary.studentsCreated++;
    const profileRef = db.collection(COLLECTIONS.profiles).doc(uid);
    if ((await profileRef.get()).data()?.["age"] === undefined) await profileRef.update({ ...profileFor(i), updatedAt: Timestamp.fromDate(realNow) });
    if (i % 100 === 99) out(`  students: ${i + 1} of ${counts.students}`);
  });

  // -- Series -----------------------------------------------------------------------------------------------------------
  const existing = new Map<string, string>(); // `${hostUid}|${pickup}` -> series id
  for (const d of (await db.collection(COLLECTIONS.series).get()).docs) {
    const s = d.data() as { hostId: string; pickupSpot: { text: string } };
    existing.set(`${s.hostId}|${s.pickupSpot.text}`, d.id);
  }
  let campusRotation = 0;
  const post = async (p: Plan, start: string, end: string): Promise<{ id: string; fresh: boolean }> => {
    const key = `${p.host}|${p.pickup}`;
    const found = existing.get(key);
    if (found) return { id: found, fresh: false };
    const campus = CAMPUS_POINT_IDS[campusRotation++ % CAMPUS_POINT_IDS.length] as string;
    const input: SeriesInput = {
      pickupSpot: { text: p.pickup, placeId: `demo-place-id-${p.pickup.replace(/\W+/g, "-").toLowerCase()}`, lat: p.lat, lng: p.lng },
      startDate: start,
      endDate: end,
      priceDollars: 5,
      vehicle: "Demo Sedan",
      maxRiders: 4,
      weekdays: p.weekdays,
      days: Object.fromEntries(p.weekdays.map((wd) => [wd, { toCampus: { departTime: p.to, campusPointId: campus, stops: [] }, fromCampus: { departTime: p.from, campusPointId: campus, stops: [] } }])),
    };
    const { draftId } = await c.routePreview(asCaller(p.host, { series: input }));
    const { seriesId } = await c.postSeries(asCaller(p.host, { draftId, series: input }));
    existing.set(key, seriesId);
    summary.seriesPosted++;
    return { id: seriesId, fresh: true };
  };
  const wrap = async <T>(what: string, fn: () => Promise<T>): Promise<T> => {
    try {
      return await fn();
    } catch (e) {
      const err = e as { code?: string; message?: string; details?: unknown };
      throw new ScriptError(`${what} failed: ${err.code ?? ""} ${err.message ?? e} ${err.details ? JSON.stringify(err.details) : ""}`);
    }
  };

  // Active: one series per host, starting tomorrow.
  const activePlans: Plan[] = Array.from({ length: counts.active }, (_, h) => ({
    host: uids[h] as string,
    pickup: `Perf Pickup ${String(h).padStart(4, "0")}, Sample Rd, Riverside, CA`,
    lat: Number((33.85 + (h % 20) * 0.01).toFixed(4)),
    lng: Number((-117.55 + (Math.floor(h / 20) % 10) * 0.02).toFixed(4)),
    weekdays: perfWeekdays(h),
    to: ["07:30", "08:00", "08:30", "09:00"][h % 4] as string,
    from: ["15:00", "15:30", "16:00", "16:30"][h % 4] as string,
  }));
  const activeIds: string[] = [];
  for (const [h, p] of activePlans.entries()) {
    activeIds.push((await wrap(`active series ${h}`, () => post(p, addDays(today, 1), addDays(today, 50)))).id);
    if (h % 50 === 49) out(`  active series: ${h + 1} of ${counts.active}`);
  }

  // dev.student hosts one weekend series, which the notification riders ask for (and perf-notify.ts keeps using).
  const devPlan: Plan = { host: devUid, pickup: DEV_SERIES_PICKUP, lat: 33.93, lng: -117.43, weekdays: ["sat", "sun"], to: "09:00", from: "13:00" };
  const devSeries = (await wrap("dev.student series", () => post(devPlan, addDays(today, 1), addDays(today, 50)))).id;

  // Ended: posted three weeks ago by the injected clock, over two weeks ago, then ended by the real daily job.
  // Cancelled: posted now, cancelled by the host. Half and half.
  const endedHosts = Array.from({ length: counts.ended }, (_, k) => counts.active + k);
  const cancelCount = Math.floor(endedHosts.length / 2);
  for (const [k, hostIndex] of endedHosts.entries()) {
    const p: Plan = {
      host: uids[hostIndex] as string,
      pickup: `Perf Past Pickup ${String(hostIndex).padStart(4, "0")}, Sample Rd, Riverside, CA`,
      lat: Number((33.9 + (k % 10) * 0.01).toFixed(4)),
      lng: Number((-117.5 + (k % 7) * 0.01).toFixed(4)),
      weekdays: perfWeekdays(hostIndex),
      to: "08:00",
      from: "15:30",
    };
    if (existing.has(`${p.host}|${p.pickup}`)) continue;
    if (k < cancelCount) {
      const { id } = await wrap(`cancelled series ${k}`, () => post(p, addDays(today, 1), addDays(today, 30)));
      await wrap(`cancel ${k}`, async () => void (await c.cancelSeries(asCaller(p.host, { seriesId: id }))));
      summary.seriesCancelled++;
    } else {
      const past = new Date(realNow.getTime() - 21 * 24 * 3600 * 1000);
      clock.now = past;
      const start = addDays(pacificDateOf(past), 1);
      await wrap(`past series ${k}`, () => post(p, start, addDays(start, 13)));
      clock.now = realNow;
      summary.seriesEnded++;
    }
  }
  if (summary.seriesEnded > 0) await wrap("end job", async () => void (await c.endSeries()));

  // -- Requests ---------------------------------------------------------------------------------------------------------
  const send = async (rider: string, seriesId: string, weekday: Weekday): Promise<boolean> => {
    if ((await db.collection(COLLECTIONS.requests).doc(requestId(seriesId, rider)).get()).exists) return false;
    await wrap(`request ${seriesId}`, async () => void (await c.sendRequest(asCaller(rider, { seriesId, weekdays: [weekday] }))));
    summary.requestsSent++;
    return true;
  };
  const firstRequestRider = counts.active + counts.ended;
  for (let k = 0; k < counts.requests; k++) {
    const s = k % counts.active;
    const wds = perfWeekdays(s);
    await send(uids[firstRequestRider + k] as string, activeIds[s] as string, wds[k % wds.length] as Weekday);
    if (k % 100 === 99) out(`  requests: ${k + 1} of ${counts.requests}`);
  }
  // dev.student's notifications: riders ask for the series dev.student hosts.
  for (let k = 0; k < counts.notifications; k++) await send(uids[firstRequestRider + k] as string, devSeries, k % 2 === 0 ? "sat" : "sun");

  // dev.student as a rider: one weekday per series. The first few series are accepted on different weekdays; every other
  // request uses a weekday that is not accepted, because a day that clashes with an accepted one is refused (RC-17).
  const accepted = new Set<Weekday>();
  let requested = 0;
  for (let j = 0; j < counts.active && requested < counts.devRequested; j++) {
    const wds = perfWeekdays(j);
    const seriesId = activeIds[j] as string;
    const rid = requestId(seriesId, devUid);
    const takeSeat = accepted.size < counts.devAccepted;
    const wd = wds.find((w) => !accepted.has(w));
    if (!wd) continue; // every weekday of this series clashes with an accepted one
    await send(devUid, seriesId, wd);
    requested++;
    if (takeSeat) {
      const status = ((await db.collection(COLLECTIONS.requests).doc(rid).get()).data() as { days?: Record<string, { status?: string }> } | undefined)?.days?.[wd]?.status;
      if (status === "pending") await wrap(`accept ${j}`, async () => void (await c.decideRequestDay(asCaller(uids[j] as string, { requestId: rid, weekday: wd, decision: "accept" }))));
      accepted.add(wd);
    }
  }

  summary.devNotifications = (await db.collection(COLLECTIONS.users).doc(devUid).collection("notifications").count().get()).data().count;
  out(
    `Perf seed (scale ${opts.scale ?? 1}): ${counts.students} students (${summary.studentsCreated} created), ${counts.active} active series, ` +
      `${summary.seriesCancelled} cancelled and ${summary.seriesEnded} ended this run, ${summary.requestsSent} requests sent this run, ` +
      `dev.student has ${summary.devNotifications} notifications. Spare riders for perf-notify: perf.${String(counts.students - counts.spare).padStart(4, "0")} to perf.${String(counts.students - 1).padStart(4, "0")}.`,
  );
  return summary;
}

export interface CliDeps {
  env: Record<string, string | undefined>;
  out: (line: string) => void;
  err: (line: string) => void;
  auth?: Auth;
  db?: Firestore;
  signUp?: SignUpCall;
}

/** Returns the process exit code. */
export async function main(argv: readonly string[], deps: CliDeps): Promise<number> {
  try {
    let scale = 1;
    for (let i = 0; i < argv.length; i++) {
      if (argv[i] === "--scale" && argv[i + 1] !== undefined) scale = Number(argv[++i]);
      else throw new ScriptError(`Unknown argument: ${argv[i]}`);
    }
    const { projectId } = resolveTarget(deps.env);
    const app = deps.auth && deps.db ? undefined : initializeApp({ projectId }, `seed-perf-${Date.now()}`);
    const auth = deps.auth ?? getAuth(app);
    const db = deps.db ?? getFirestore(app!);
    const signUp = deps.signUp ?? callableSignUp(projectId, deps.env["FUNCTIONS_EMULATOR_HOST"] ?? "127.0.0.1:5001");
    await seedPerf({ auth, db, signUp, out: deps.out }, { scale });
    return 0;
  } catch (e) {
    deps.err(`Error: ${(e as Error).message}`);
    return 1;
  }
}

if (import.meta.main) {
  process.exit(await main(process.argv.slice(2), { env: process.env, out: (l) => console.log(l), err: (l) => console.error(l) }));
}
