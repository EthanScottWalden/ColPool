import { describe, it, before, after } from "node:test";
import assert from "node:assert/strict";
import { initializeApp } from "firebase-admin/app";
import { getAuth } from "firebase-admin/auth";
import { getFirestore } from "firebase-admin/firestore";
import { DEV_ACCOUNTS, seedDevAccounts, type SignUpCall } from "../../scripts/seed-dev-accounts.ts";
import { seedReferenceData } from "../../scripts/seed-reference-data.ts";
import { DEV_SERIES_PICKUP, main, perfCounts, perfEmail, perfWeekdays, seedPerf } from "../../scripts/seed-perf.ts";
import { writeSignUpDocs } from "../../src/signUp.ts";
import type { SeriesDoc } from "../../src/shared/schema/series.ts";

// Fake data only. A stand-in for the signUp callable creates the Auth user and sign-up docs (the Functions emulator is
// not part of npm test); every other step runs the real handlers. Small scale: the full dataset takes minutes.
const app = initializeApp({ projectId: "demo-colpool" }, "seed-perf-test");
const auth = getAuth(app);
const db = getFirestore(app);
const signUp: SignUpCall = async (i) => {
  const uid = (await auth.createUser({ email: i.email, password: i.password })).uid;
  await writeSignUpDocs(db, uid, { email: i.email, firstName: i.firstName, lastName: i.lastName });
  return uid;
};
const SCALE = 0.03;
const COLS = ["series", "seriesDrafts", "requests", "profiles", "users", "consents", "privateDetails", "profileAccess", "schedules", "campusPoints", "options"];

async function clean() {
  for (const c of COLS) await db.recursiveDelete(db.collection(c));
  const emails = [...DEV_ACCOUNTS.map((a) => a.email), ...Array.from({ length: perfCounts(SCALE).students }, (_, i) => perfEmail(i))];
  for (const email of emails) {
    try {
      await auth.deleteUser((await auth.getUserByEmail(email)).uid);
    } catch {
      /* not there */
    }
  }
}

describe("seed-perf", () => {
  before(async () => {
    await clean();
    await seedReferenceData(db);
    await seedDevAccounts({ auth, db, signUp });
  });
  after(clean);

  it("sizes: full scale is the ADR 0020 dataset", () => {
    const f = perfCounts(1);
    assert.deepEqual([f.students, f.active, f.ended, f.requests, f.notifications, f.spare, f.devRequested, f.devAccepted], [1000, 200, 100, 600, 100, 100, 20, 3]);
    assert.throws(() => perfCounts(0), /--scale/);
    assert.throws(() => perfCounts(2), /--scale/);
  });

  it("every host's weekdays are three to five of Monday to Friday", () => {
    for (let h = 0; h < 200; h++) {
      const w = perfWeekdays(h);
      assert.ok(w.length >= 3 && w.length <= 5);
      assert.ok(w.every((d) => ["mon", "tue", "wed", "thu", "fri"].includes(d)));
    }
  });

  it("builds the dataset through the real handlers, and a re-run adds nothing", async () => {
    const c = perfCounts(SCALE);
    const first = await seedPerf({ auth, db, signUp }, { scale: SCALE });
    assert.equal(first.studentsCreated, c.students);
    assert.equal(first.seriesCancelled + first.seriesEnded, c.ended);

    const all = (await db.collection("series").get()).docs.map((d) => d.data() as SeriesDoc);
    const active = all.filter((s) => s.status === "active");
    // Active: one per host from distinct hosts, plus dev.student's own.
    assert.equal(active.length, c.active + 1);
    assert.equal(new Set(active.map((s) => s.hostId)).size, c.active + 1);
    assert.ok(active.filter((s) => s.pickupSpot.text !== DEV_SERIES_PICKUP).every((s) => s.weekdays.length >= 3 && s.weekdays.length <= 5));
    assert.equal(all.filter((s) => s.status === "cancelled").length, first.seriesCancelled);
    assert.equal(all.filter((s) => s.status === "ended").length, first.seriesEnded);

    const devUid = (await auth.getUserByEmail("dev.student@calbaptist.edu")).uid;
    const requests = (await db.collection("requests").get()).docs.map((d) => d.data() as { riderId: string; days: Record<string, { status: string }> });
    assert.equal(requests.filter((r) => r.riderId === devUid).length, c.devRequested);
    const devAccepted = requests.filter((r) => r.riderId === devUid).flatMap((r) => Object.values(r.days)).filter((d) => d.status === "accepted").length;
    assert.equal(devAccepted, c.devAccepted);
    assert.equal(requests.length, c.requests + c.notifications + c.devRequested);
    // dev.student's notifications: one per rider asking for the hosted series, plus the accepted-day notifications.
    const notes = await db.collection("users").doc(devUid).collection("notifications").get();
    assert.equal(notes.docs.filter((d) => d.id.startsWith("request_new_")).length, c.notifications);
    // Spare riders are untouched: no request from them.
    const spare = await auth.getUserByEmail(perfEmail(c.students - 1));
    assert.ok(!requests.some((r) => r.riderId === spare.uid));

    const before = (await db.collection("requests").get()).size;
    const again = await seedPerf({ auth, db, signUp }, { scale: SCALE });
    assert.deepEqual([again.studentsCreated, again.seriesPosted, again.requestsSent], [0, 0, 0]);
    assert.equal((await db.collection("requests").get()).size, before);
  });

  it("refuses to run without the emulator hosts or on a real project", async () => {
    const errs: string[] = [];
    assert.equal(await main([], { env: {}, out: () => {}, err: (l) => errs.push(l) }), 1);
    assert.match(errs[0] ?? "", /emulators only/);
    assert.equal(await main([], { env: { FIREBASE_AUTH_EMULATOR_HOST: "127.0.0.1:9099", FIRESTORE_EMULATOR_HOST: "127.0.0.1:8080", GCLOUD_PROJECT: "colpool-prod" }, out: () => {}, err: (l) => errs.push(l) }), 1);
    assert.match(errs[1] ?? "", /demo-/);
    assert.equal(await main(["--bogus"], { env: {}, out: () => {}, err: (l) => errs.push(l) }), 1);
    assert.match(errs[2] ?? "", /Unknown argument/);
  });
});
