// One command for local development: builds Functions, starts Auth + Firestore + Functions emulators,
// waits for the ports, seeds reference data and the demo accounts, prints the account table, then keeps
// the emulators in the foreground. Ctrl+C (or Stop in the IDE) shuts them down. Data is not persisted.
// No shell is used. Emulator-only: the seed scripts refuse anything else.
// `--perf` (npm run emulators:perf, #50, ADR 0020): seeds the MVP-scale performance dataset (seed-perf.ts) instead of the activity seed.
import { spawn, spawnSync } from "node:child_process";
import { existsSync, writeFileSync } from "node:fs";
import { connect } from "node:net";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const perf = process.argv.includes("--perf");
const functionsDir = resolve(dirname(fileURLToPath(import.meta.url)), "..");
const PROJECT = "demo-colpool";
const PORTS = [9099, 8080, 5001];
const WAIT_MS = 180_000;
const bin = (name) => join(functionsDir, "node_modules", ".bin", name);

// The routePreview function declares the ROUTES_API_KEY secret. The emulator reads it from this git-ignored file.
// The value is a fake: the function uses a straight-line stand-in on a demo- project and never calls Routes.
const secretFile = join(functionsDir, ".secret.local");
if (!existsSync(secretFile)) writeFileSync(secretFile, "ROUTES_API_KEY=emulator-fake\n");

// Same build as the `preemulators` hook.
const build = spawnSync(bin("tsc"), ["-p", "tsconfig.json"], { cwd: functionsDir, stdio: "inherit", shell: false });
if (build.status !== 0) process.exit(build.status ?? 1);

const emulators = spawn(
  process.execPath,
  [join(functionsDir, "scripts", "emulator-env.mjs"), "emulators:start", "--only", "auth,firestore,functions", "--project", PROJECT],
  { cwd: functionsDir, stdio: "inherit", shell: false },
);
let stopping = false;
let failed = false;
for (const sig of ["SIGINT", "SIGTERM", "SIGHUP"]) {
  process.on(sig, () => {
    stopping = true;
    emulators.kill(sig === "SIGHUP" ? "SIGTERM" : sig);
  });
}
emulators.on("exit", (code, signal) => process.exit(failed ? 1 : (code ?? (signal ? (stopping ? 0 : 1) : 0))));

const portOpen = (port) =>
  new Promise((ok) => {
    const s = connect({ port, host: "127.0.0.1" });
    s.once("connect", () => (s.destroy(), ok(true)));
    s.once("error", () => (s.destroy(), ok(false)));
  });

async function waitForPorts() {
  const deadline = Date.now() + WAIT_MS;
  while (Date.now() < deadline) {
    if ((await Promise.all(PORTS.map(portOpen))).every(Boolean)) return;
    await new Promise((r) => setTimeout(r, 500));
  }
  throw new Error(`Emulators did not answer on ports ${PORTS.join(", ")} within ${WAIT_MS / 1000}s.`);
}

function runSeed(script, args = []) {
  return new Promise((ok) => {
    const child = spawn(process.execPath, [join(functionsDir, "scripts", script), ...args], {
      cwd: functionsDir,
      stdio: "inherit",
      shell: false,
      env: {
        ...process.env,
        FIREBASE_AUTH_EMULATOR_HOST: "127.0.0.1:9099",
        FIRESTORE_EMULATOR_HOST: "127.0.0.1:8080",
        GCLOUD_PROJECT: PROJECT,
      },
    });
    child.on("exit", (code) => ok(code === 0));
  });
}

try {
  await waitForPorts();
  // Functions are loaded a moment after the port opens; retry the account seed once if signUp isn't ready.
  if (!(await runSeed("seed-reference-data.ts"))) throw new Error("seed-reference-data failed.");
  // dev.staff is created LAST (below): the Android build waits for it to sign in and takes that as "everything is seeded".
  let seeded = await runSeed("seed-dev-accounts.ts", ["--skip-staff"]);
  for (let i = 0; !seeded && i < 5 && !stopping; i++) {
    await new Promise((r) => setTimeout(r, 3000));
    seeded = await runSeed("seed-dev-accounts.ts", ["--skip-staff"]);
  }
  if (!seeded) throw new Error("seed-dev-accounts failed.");
  // Past trips and current activity for the export and student screens. Not essential: a failure only warns.
  // A scenario cut off half way is skipped on a re-run; fine, because emulator data is not persisted (restart for a clean seed).
  // With --perf, the dataset is 1,000 students and 300 series (several minutes); the app waits for dev.staff, which comes last.
  const activityOk = await runSeed(perf ? "seed-perf.ts" : "seed-dev-activity.ts");
  if (!(await runSeed("seed-dev-accounts.ts"))) throw new Error("seed-dev-accounts (staff account) failed.");
  if (activityOk) console.log("\nEmulators are ready and seeded. Press Ctrl+C (or Stop) to shut down.");
  else console.warn(`\nWARNING: ${perf ? "seed-perf" : "seed-dev-activity"} failed, so the history and activity data is missing or partial (the accounts work). Restart the emulators to try again. Press Ctrl+C (or Stop) to shut down.`);
} catch (e) {
  console.error(`\n${e.message}`);
  failed = true;
  stopping = true;
  emulators.kill("SIGTERM");
  setTimeout(() => process.exit(1), 10_000).unref();
}
