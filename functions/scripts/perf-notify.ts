// Developer-run script (#50, ADR 0020): fires timed notification events at dev.student on the EMULATORS.
// Each event is one perf rider (a "spare" student left over by seed-perf.ts) sending a request for the series dev.student
// hosts, through the real sendRequest callable on the Functions emulator. dev.student gets a "request_new" notification.
// The CSV holds the notification doc id and t0 (the host clock, epoch ms, taken just before the call); perf-report.ts
// joins it with the app's Logcat lines. Same emulator-only guard as seed-dev-accounts.ts. Never deployed.
// Usage: node scripts/perf-notify.ts [--count 60] [--interval 12] [--out perf-notify.csv] [--first <spare rider number>]
import { appendFileSync, writeFileSync } from "node:fs";
import { initializeApp } from "firebase/app";
import { connectAuthEmulator, getAuth, signInWithEmailAndPassword } from "firebase/auth";
import { connectFunctionsEmulator, getFunctions, httpsCallable } from "firebase/functions";
import { initializeApp as initializeAdmin } from "firebase-admin/app";
import { getAuth as getAdminAuth } from "firebase-admin/auth";
import { getFirestore } from "firebase-admin/firestore";
import { COLLECTIONS } from "../src/shared/schema/collections.ts";
import { DEV_EMAIL, DEV_SERIES_PICKUP, perfCounts, perfEmail } from "./seed-perf.ts";
import { DEV_PASSWORD, ScriptError, resolveTarget } from "./seed-dev-accounts.ts";

export interface NotifyArgs {
  count: number;
  /** Seconds between the starts of two events. */
  interval: number;
  out: string;
  /** Number of the first rider (perf.NNNN). Default: the first spare rider of the full dataset. */
  first: number;
}

export function parseArgs(argv: readonly string[]): NotifyArgs {
  const a: NotifyArgs = { count: 60, interval: 12, out: "perf-notify.csv", first: perfCounts(1).students - perfCounts(1).spare };
  for (let i = 0; i < argv.length; i++) {
    const flag = argv[i];
    const value = argv[i + 1];
    if (value === undefined) throw new ScriptError(`Missing value for ${flag}.`);
    i++;
    if (flag === "--count") a.count = Number(value);
    else if (flag === "--interval") a.interval = Number(value);
    else if (flag === "--out") a.out = value;
    else if (flag === "--first") a.first = Number(value);
    else throw new ScriptError(`Unknown argument: ${flag}`);
  }
  if (!Number.isInteger(a.count) || a.count < 1) throw new ScriptError("--count must be a whole number of at least 1.");
  if (!(a.interval >= 0)) throw new ScriptError("--interval must be 0 or more seconds.");
  if (!Number.isInteger(a.first) || a.first < 0) throw new ScriptError("--first must be a whole number.");
  return a;
}

export const CSV_HEADER = "id,t0_ms";
export const csvLine = (id: string, t0Ms: number): string => `${id},${t0Ms}`;

const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms));

export async function main(argv: readonly string[], env: Record<string, string | undefined>, out: (l: string) => void, err: (l: string) => void): Promise<number> {
  try {
    const args = parseArgs(argv);
    const { projectId } = resolveTarget(env);
    const authHost = env["FIREBASE_AUTH_EMULATOR_HOST"] as string;
    const [fnHost, fnPort] = (env["FUNCTIONS_EMULATOR_HOST"] ?? "127.0.0.1:5001").split(":") as [string, string];

    // Admin SDK (emulator) only to find dev.student's series and to confirm each notification arrived.
    const admin = initializeAdmin({ projectId }, `perf-notify-admin-${Date.now()}`);
    const devUid = (await getAdminAuth(admin).getUserByEmail(DEV_EMAIL)).uid;
    const db = getFirestore(admin);
    const mine = await db.collection(COLLECTIONS.series).where("hostId", "==", devUid).get();
    const series = mine.docs.find((d) => (d.data() as { pickupSpot: { text: string } }).pickupSpot.text === DEV_SERIES_PICKUP);
    if (!series) throw new ScriptError("dev.student's perf series was not found. Run `npm run emulators:perf` (seed-perf.ts) first.");

    // Client SDK, as the app does it: sign in as the rider, call the callable.
    const app = initializeApp({ apiKey: "demo-key", projectId }, `perf-notify-${Date.now()}`);
    const auth = getAuth(app);
    connectAuthEmulator(auth, `http://${authHost}`, { disableWarnings: true });
    const functions = getFunctions(app, "us-west2");
    connectFunctionsEmulator(functions, fnHost, Number(fnPort));
    const sendRequest = httpsCallable<{ seriesId: string; weekdays: string[] }, { requestId: string }>(functions, "sendRequest");

    writeFileSync(args.out, `${CSV_HEADER}\n`);
    const ids: string[] = [];
    const started = Date.now();
    for (let n = 0; n < args.count; n++) {
      const wait = started + n * args.interval * 1000 - Date.now();
      if (wait > 0) await sleep(wait);
      const email = perfEmail(args.first + n);
      await signInWithEmailAndPassword(auth, email, DEV_PASSWORD); // before t0, so only the event itself is timed
      const t0 = Date.now();
      const res = await sendRequest({ seriesId: series.id, weekdays: [n % 2 === 0 ? "sat" : "sun"] });
      const id = `request_new_${res.data.requestId}`;
      appendFileSync(args.out, `${csvLine(id, t0)}\n`);
      ids.push(id);
      out(`event ${n + 1} of ${args.count}: t0=${t0} id=${id}`);
    }
    let missing = 0;
    for (const id of ids) if (!(await db.collection(COLLECTIONS.users).doc(devUid).collection("notifications").doc(id).get()).exists) missing++;
    if (missing > 0) throw new ScriptError(`${missing} of ${ids.length} notification docs were not found for dev.student.`);
    out(`Done: ${ids.length} events, ${args.out} written. Run: npm run perf:report -- --logcat <file> --csv ${args.out} --skew-ms <n>`);
    return 0;
  } catch (e) {
    err(`Error: ${(e as Error).message}`);
    return 1;
  }
}

if (import.meta.main) {
  process.exit(await main(process.argv.slice(2), process.env, (l) => console.log(l), (l) => console.error(l)));
}
