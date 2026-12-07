import { describe, it, before, after } from "node:test";
import assert from "node:assert/strict";
import { initializeApp } from "firebase-admin/app";
import { getAuth } from "firebase-admin/auth";
import { getFirestore, Timestamp, type Firestore } from "firebase-admin/firestore";
import type { CallableRequest } from "firebase-functions/v2/https";
import { ACTIVITY_STUDENTS, seedDevActivity } from "../../scripts/seed-dev-activity.ts";
import { DEV_ACCOUNTS, seedDevAccounts, type SignUpCall } from "../../scripts/seed-dev-accounts.ts";
import { seedReferenceData } from "../../scripts/seed-reference-data.ts";
import { firstDateOnWeekday } from "../../src/shared/time/pacific.ts";
import { createExportTripsHandler } from "../../src/exportTrips.ts";
import { writeSignUpDocs } from "../../src/signUp.ts";
import { INSTITUTION_CLAIM_KEY } from "../helpers/personas.ts";
import { REQUEST_DAY_STATUSES, type RequestDoc } from "../../src/shared/schema/request.ts";
import type { SeriesDoc } from "../../src/shared/schema/series.ts";
import type { ProfileDoc, RosterDoc } from "../../src/shared/schema/types.ts";
import { buildProfileOptionsDoc } from "../../src/shared/schema/options.ts";
import { WEEKDAYS } from "../../src/shared/schema/weekday.ts";

// Fake data only. The real signUp callable needs the Functions emulator (not run by npm test), so a stand-in creates
// the Auth user and the signUp docs, as seed-dev-accounts.test.ts does. Every other step runs the real handlers.
const app = initializeApp({ projectId: "demo-colpool" }, "seed-dev-activity-test");
const auth = getAuth(app);
const db = getFirestore(app);
const signUp: SignUpCall = async (i) => {
  const uid = (await auth.createUser({ email: i.email, password: i.password })).uid;
  await writeSignUpDocs(db, uid, { email: i.email, firstName: i.firstName, lastName: i.lastName });
  return uid;
};

// Thursday 2026-12-03 12:00 PST. Nine weeks back (2026-10-01) spans the 2026-11-01 daylight-saving change.
const NOW = new Date("2026-12-03T20:00:00Z");
const FROM = "2026-10-01";
const TO = "2026-12-03";
const logs: string[] = [];
const exportTrips = createExportTripsHandler({ db, now: () => NOW, logger: { info: (m) => logs.push(m), error: (m) => logs.push(m) } });
const req = (data: unknown): CallableRequest<unknown> =>
  ({ data, auth: { uid: "inst", token: { [INSTITUTION_CLAIM_KEY]: true } as never, rawToken: "x" }, rawRequest: {} as never, acceptsStreaming: false }) as CallableRequest<unknown>;

const COLS = ["series", "seriesDrafts", "requests", "profiles", "users", "consents", "privateDetails", "profileAccess", "schedules", "campusPoints", "options"];
async function clean() {
  for (const c of COLS) await db.recursiveDelete(db.collection(c));
  for (const email of [...DEV_ACCOUNTS.map((a) => a.email), ...ACTIVITY_STUDENTS.map((s) => s.email)]) {
    try {
      await auth.deleteUser((await auth.getUserByEmail(email)).uid);
    } catch {
      /* not there */
    }
  }
}

/** Every doc under every collection (and subcollection), as plain JSON, for the "changes nothing" check. */
async function snapshot(d: Firestore): Promise<Record<string, unknown>> {
  const out: Record<string, unknown> = {};
  const walk = async (cols: FirebaseFirestore.CollectionReference[]) => {
    for (const col of cols) {
      for (const doc of (await col.get()).docs) {
        out[doc.ref.path] = JSON.parse(JSON.stringify(doc.data(), (_k, v) => (v instanceof Timestamp ? v.toMillis() : v)));
        await walk(await doc.ref.listCollections());
      }
    }
  };
  await walk(await d.listCollections());
  return out;
}

/** Parser for the always-quoted CSV (handles "" inside a field and commas). */
function parseCsv(csv: string): string[][] {
  const text = csv.slice(1); // BOM
  const rows: string[][] = [];
  let row: string[] = [];
  let field = "";
  let q = false;
  for (let i = 0; i < text.length; i++) {
    const ch = text[i] as string;
    if (q) {
      if (ch === '"' && text[i + 1] === '"') (field += '"', i++);
      else if (ch === '"') q = false;
      else field += ch;
    } else if (ch === '"') q = true;
    else if (ch === ",") (row.push(field), (field = ""));
    else if (ch === "\r") continue;
    else if (ch === "\n") (row.push(field), rows.push(row), (row = []), (field = ""));
    else field += ch;
  }
  return rows;
}

const P = {
  h1: "Demo Pickup 01", h2: 'Demo "Lancer Lot"', h3: "Demo Pickup 03", h4: "Demo Pickup 04", h5: "Demo Pickup 05",
  h6: "Demo Pickup 06", h7: "Demo Pickup 07", h8: "Demo Pickup 08", h9: "Demo Pickup 09", h10: "Demo Pickup 10", z1: "Demo Pickup 11",
};

describe("seed-dev-activity (emulator, fixed clock Thu 2026-12-03)", () => {
  let csv = "";
  let rows: string[][] = [];
  let summary: Record<string, number> = {};
  let after1: Record<string, unknown> = {};
  let startedAt = 0;

  before(async () => {
    assert.ok(process.env["FIREBASE_AUTH_EMULATOR_HOST"], "run via emulators:exec");
    await clean();
    await seedReferenceData(db);
    await seedDevAccounts({ auth, db, signUp });
    startedAt = Date.now();
    const first = await seedDevActivity({ auth, db, signUp, now: () => NOW });
    assert.equal(first.studentsCreated.length, ACTIVITY_STUDENTS.length);
    assert.deepEqual(first.historySeries, { seeded: 11, skipped: 0 });
    assert.deepEqual(first.currentSeries, { seeded: 5, skipped: 0 });
    after1 = await snapshot(db);
    const res = await exportTrips(req({ from: FROM, to: TO }));
    csv = res.csv;
    summary = { ...res.summary };
    rows = parseCsv(csv).slice(2).filter((r) => r.length > 1);
  });
  after(clean);

  /** Trip-date cells of the rows for one student, role and series (series chosen by its pickup text prefix). */
  const trips = (name: string, role: "Host" | "Rider", pickup: string): string[] =>
    rows.filter((r) => r[0] === name && r[2] === role && (r[4] as string).startsWith(pickup)).map((r) => r[5] as string);

  it("a second run changes nothing and creates no account", async () => {
    const second = await seedDevActivity({ auth, db, signUp, now: () => NOW });
    assert.equal(second.studentsCreated.length, 0);
    assert.deepEqual(second.historySeries, { seeded: 0, skipped: 11 });
    assert.deepEqual(second.currentSeries, { seeded: 0, skipped: 5 });
    assert.deepEqual(await snapshot(db), after1);
    // Regression (CI): run 2 starts right after run 1, so a time-window re-stamp would catch run 1's real-clock
    // notifications. The current-activity notifications must keep their real-clock stamps.
    const me = (await auth.getUserByEmail("dev.student@calbaptist.edu")).uid;
    const mine = (await db.collection("users").doc(me).collection("notifications").get()).docs;
    assert.equal(mine.length, 5);
    for (const d of mine) assert.ok((d.data()["createdAt"] as Timestamp).toMillis() >= startedAt, "current notification keeps its real-clock stamp");
  });

  it("repeated back-to-back runs stay unchanged", async () => {
    for (let i = 0; i < 3; i++) {
      await seedDevActivity({ auth, db, signUp, now: () => NOW });
      assert.deepEqual(await snapshot(db), after1);
    }
  });

  it("export over the last nine weeks (spans the 2026-11-01 daylight-saving change): totals", () => {
    assert.deepEqual({ rows: summary["rows"], students: summary["students"], riderTrips: summary["riderTrips"] }, { rows: 89, students: 12, riderTrips: 78 });
    assert.equal(rows.length, 89);
  });

  it("RC-23 timing: only trips whose departure is after the acceptance (and before a leave, removal or cancel) count", () => {
    // 1. Emma accepted Wed 10/21 12:30 on a Tue/Thu series: Tue 10/20 is before it, so only 10/27 and 11/3.
    assert.deepEqual(trips("Emma Kowalski", "Rider", P.h2), ["Tue 10/27", "Tue 11/3"]);
    // 2. Gabriel accepted Fri 10/23 07:40, 10 minutes after the 07:30 departure: that Friday is out, the next counts.
    assert.deepEqual(trips("Gabriel Santos", "Rider", P.h1), ["Fri 10/30"]);
    // 3a. H3 (08:30 departures) cancelled Mon 11/2 07:50, before departure: Mon 11/2 and everything after is out.
    assert.deepEqual(trips("Farah Haddad", "Rider", P.h3), ["Mon 10/19; Thu 10/22", "Mon 10/26; Thu 10/29"]);
    // 3b. H8 (07:30) cancelled Tue 10/27 07:50, after departure: that Tuesday counts, nothing later.
    assert.deepEqual(trips("Isaiah Brooks", "Rider", P.h8), ["Tue 10/20", "Tue 10/27"]);
    assert.deepEqual(trips("Hannah Park", "Host", P.h8), ["Tue 10/20", "Tue 10/27"]); // Thursdays had no rider
    // 4. Isaiah left Fridays Tue 11/10 09:00: Fri 10/30 and 11/6 count, Fri 11/13 does not. Jada was removed from Wednesdays
    //    Mon 11/9 09:00: Wed 10/28 and 11/4 count, Wed 11/11 does not.
    assert.deepEqual(trips("Isaiah Brooks", "Rider", P.h4), ["Wed 10/28; Fri 10/30", "Wed 11/4; Fri 11/6", "Wed 11/11", "Wed 11/18"]);
    assert.deepEqual(trips("Jada Whitfield", "Rider", P.h4), ["Wed 10/28", "Wed 11/4"]);
    // 5. Departures on both sides of the daylight-saving change (Sun 11/1).
    assert.deepEqual(trips("José Núñez", "Rider", P.h2), ["Tue 10/13; Thu 10/15", "Tue 10/20; Thu 10/22", "Tue 10/27; Thu 10/29", "Tue 11/3; Thu 11/5"]);
    // 6. H4 ends Wed 11/18: no Friday 11/20 trip, and Fri 11/13 had no rider left.
    assert.deepEqual(trips("José Núñez", "Host", P.h4), ["Wed 10/28; Fri 10/30", "Wed 11/4; Fri 11/6", "Wed 11/11", "Wed 11/18"]);
    // 7. Today (Thu 12/3): departure 13:30, "now" is 12:00, so it counts as scheduled.
    assert.deepEqual(trips("Luca Moretti", "Rider", P.z1).slice(-1), ["Thu 12/3"]);
    assert.deepEqual(trips("Zoë Whitfield", "Host", P.z1), ["Thu 11/19", "Thu 11/26", "Thu 12/3"]);
  });

  it("rows and weeks: weekends, two series in a week, host and rider in a week", () => {
    // 8. Saturday and Sunday belong to the Monday-to-Sunday week that started before them (Sat 10/31 and Sun 11/1 share a row).
    assert.deepEqual(trips("Gabriel Santos", "Rider", P.h9), ["Sat 10/24; Sun 10/25", "Sat 10/31; Sun 11/1", "Sat 11/7; Sun 11/8", "Sat 11/14; Sun 11/15"]);
    assert.deepEqual(trips("Chloe Bennett-Hayes", "Rider", P.h9), ["Sun 10/25", "Sun 11/1", "Sun 11/8", "Sun 11/15"]);
    // 9. Gabriel rides three series in the week of Mon 10/26: three Rider rows.
    const week = [trips("Gabriel Santos", "Rider", P.h3), trips("Gabriel Santos", "Rider", P.h1), trips("Gabriel Santos", "Rider", P.h9)].flat();
    for (const t of ["Mon 10/26", "Fri 10/30", "Sat 10/31; Sun 11/1"]) assert.ok(week.includes(t), t);
    // 10. Emma hosts one series and rides another in the week of Mon 11/2.
    assert.ok(trips("Emma Kowalski", "Host", P.h5).includes("Mon 11/2; Wed 11/4"));
    assert.ok(trips("Emma Kowalski", "Rider", P.h2).includes("Tue 11/3"));
  });

  it("what does not count: cancelled before any trip, no accepted rider, pending, declined", () => {
    const text = (p: string) => rows.filter((r) => (r[4] as string).startsWith(p));
    assert.equal(text(P.h10).length, 0, "H10 cancelled before its first trip: no rows (Luca hosts it, Chloe was accepted)");
    assert.equal(text(P.h6).length, 0, "H6 had no accepted rider: no host row, and the declined and closed-pending riders have none");
    assert.deepEqual(trips("Hannah Park", "Rider", P.h3), [], "pending, then closed");
    assert.deepEqual(trips("Jada Whitfield", "Rider", P.h5), [], "still pending on a running series");
    assert.deepEqual(trips("Emma Kowalski", "Rider", P.h4), [], "declined");
    assert.deepEqual(trips("Farah Haddad", "Host", P.h6), []);
    assert.ok(trips("Farah Haddad", "Host", P.h9).length > 0, "Farah's other (weekend) series still counts");
  });

  it("CSV: accents, apostrophe, hyphen, comma and double quote, sort tie-break, current name", () => {
    for (const name of ["José Núñez", "Brandon O'Connor", "Chloe Bennett-Hayes", "Zoë Whitfield"]) assert.ok(rows.some((r) => r[0] === name), name);
    assert.ok(csv.includes('"Demo ""Lancer Lot"", 4200 Demo Blvd, Riverside, CA"'), "quote doubled, comma kept inside the field");
    assert.ok(rows.some((r) => r[4] === 'Demo "Lancer Lot", 4200 Demo Blvd, Riverside, CA'));
    // 15. Hanna signed up, then renamed to Hannah: the export shows only the current name.
    assert.ok(!csv.includes("Hanna Park"));
    assert.ok(rows.some((r) => r[0] === "Hannah Park"));
    // Same last name, same week (Mon 11/16): Jada before Zoë (first name breaks the tie).
    const wk = rows.map((r) => `${r[0]}|${r[5]}`);
    const j = wk.indexOf("Jada Whitfield|Fri 11/20");
    const z = wk.indexOf("Zoë Whitfield|Thu 11/19");
    assert.ok(j >= 0 && z > j, "Jada Whitfield sorts before Zoë Whitfield");
  });

  it("stored docs satisfy the shared schema types", async () => {
    const options = buildProfileOptionsDoc();
    const num = (v: unknown) => typeof v === "number" && Number.isFinite(v);
    for (const doc of (await db.collection("series").get()).docs) {
      const s = doc.data() as SeriesDoc;
      assert.ok(["active", "cancelled", "ended"].includes(s.status));
      assert.ok(s.postedAt instanceof Timestamp && s.inputHash.length === 64 && s.pickupSpot.placeId.startsWith("demo-place-id"));
      for (const wd of s.weekdays) {
        assert.ok(WEEKDAYS.includes(wd));
        const day = s.days[wd];
        assert.ok(day && Number.isInteger(day.toCampus.route.totalMeters) && day.toCampus.route.totalMeters > 0, "route meters stored");
        assert.ok(Number.isInteger(day.fromCampus.route.totalMeters) && s.lastDepartureAt[wd] instanceof Timestamp && num(s.openSeats[wd]));
      }
      // History is timestamped in the past; only the current series (start after 12-03) carries a real "posted" time.
      if (s.startDate <= TO) assert.ok(s.postedAt.toMillis() < NOW.getTime(), "history posted in the past");
      if (s.status === "cancelled") assert.ok(s.cancelledAt instanceof Timestamp && s.cancelledAt.toMillis() < NOW.getTime());
      if (s.status === "ended") assert.ok(s.endedAt instanceof Timestamp && s.endedAt.toMillis() < NOW.getTime());
      for (const r of (await doc.ref.collection("rosters").get()).docs) {
        const roster = r.data() as RosterDoc;
        assert.ok(WEEKDAYS.includes(r.id as never) && roster.hostId === s.hostId && Array.isArray(roster.riderIds));
      }
    }
    for (const doc of (await db.collection("requests").get()).docs) {
      const r = doc.data() as RequestDoc;
      assert.equal(doc.id, `${r.seriesId}_${r.riderId}`);
      assert.ok(r.createdAt instanceof Timestamp);
      for (const d of Object.values(r.days)) {
        assert.ok(REQUEST_DAY_STATUSES.includes(d.status));
        if (d.status === "accepted") assert.ok(d.acceptedAt instanceof Timestamp);
      }
    }
    for (const s of ACTIVITY_STUDENTS) {
      const uid = (await auth.getUserByEmail(s.email)).uid;
      const p = (await db.collection("profiles").doc(uid).get()).data() as ProfileDoc;
      assert.ok(p.age !== undefined && p.age >= 18 && p.aboutMe && p.aboutMe.length <= 300);
      assert.ok(options.genderIds.includes(p.gender as string) && options.yearIds.includes(p.year as string) && options.majorIds.includes(p.major as string));
      assert.ok(p.interests?.every((i) => options.interestIds.includes(i)) && new Set(p.interests).size === p.interests?.length);
      assert.ok(p.traits?.every((i) => options.traitIds.includes(i)) && new Set(p.traits).size === p.traits?.length);
      const pd = (await db.collection("privateDetails").doc(uid).get()).data() as { startingAddress: { text: string; placeId: string; lat: number; lng: number } };
      assert.ok(pd.startingAddress.placeId.startsWith("demo-place-id-dev-") && pd.startingAddress.text.includes("Riverside"));
      assert.ok((await db.collection("consents").doc(uid).get()).exists);
    }
  });

  it("current activity for dev.student, and the other dev accounts are untouched", async () => {
    const uidOf = async (e: string) => (await auth.getUserByEmail(e)).uid;
    const me = await uidOf("dev.student@calbaptist.edu");
    const byPickup = async (prefix: string) => {
      const snap = await db.collection("series").get();
      const d = snap.docs.find((x) => (x.data() as SeriesDoc).pickupSpot.text.startsWith(prefix));
      assert.ok(d, prefix);
      return { id: d.id, s: d.data() as SeriesDoc };
    };
    const reqOf = async (seriesId: string, uid: string) => (await db.collection("requests").doc(`${seriesId}_${uid}`).get()).data() as RequestDoc;
    const st = (r: RequestDoc) => Object.fromEntries(Object.entries(r.days).map(([k, v]) => [k, v.status]));

    const c1 = await byPickup("Demo Pickup 21");
    assert.deepEqual(st(await reqOf(c1.id, me)), { mon: "accepted", wed: "accepted", fri: "declined" });
    const c3 = await byPickup("Demo Pickup 23");
    assert.deepEqual(st(await reqOf(c3.id, me)), { fri: "pending" });
    const c2 = await byPickup("Demo Pickup 22");
    assert.deepEqual(c2.s.openSeats, { tue: 0, thu: 0 }, "the full series");
    assert.deepEqual(c2.s.openWeekdays, []);
    const c4 = await byPickup("Demo Pickup 24");
    assert.equal(c4.s.status, "active");
    assert.ok(Object.values(c4.s.openSeats).every((n) => n === 4));
    const sd = await byPickup("Demo Pickup 25");
    assert.equal(sd.s.hostId, me);
    assert.deepEqual(st(await reqOf(sd.id, await uidOf("dev.farah@calbaptist.edu"))), { tue: "accepted", thu: "accepted" });
    assert.deepEqual(st(await reqOf(sd.id, await uidOf("dev.emma@calbaptist.edu"))), { tue: "pending", thu: "pending" });
    // The seed plans every series to start 2026-12-04; posting saves the first riding day on or after it (ADR 0019).
    for (const s of [c1, c2, c3, c4, sd]) {
      const first = s.s.weekdays.map((wd) => firstDateOnWeekday("2026-12-04", s.s.endDate, wd)).filter((d): d is string => d !== null).sort()[0];
      assert.equal(s.s.startDate, first);
    }

    const types = async (uid: string) => (await db.collection("users").doc(uid).collection("notifications").get()).docs.map((d) => d.data()["type"] as string).sort();
    assert.deepEqual(await types(me), ["day_accepted", "day_accepted", "day_declined", "request_new", "request_new"]);

    // dev.newstudent, dev.noconsent and dev.staff: nothing added.
    for (const e of ["dev.newstudent@calbaptist.edu", "dev.noconsent@calbaptist.edu", "dev.staff@calbaptist.edu"]) {
      const uid = await uidOf(e);
      assert.equal((await db.collection("users").doc(uid).collection("notifications").get()).size, 0);
      assert.equal((await db.collection("privateDetails").doc(uid).get()).exists, false);
      assert.equal((await db.collection("schedules").doc(uid).get()).exists, false);
    }
    // History notifications exist where the callables write them (cancel, end, removal, decline), dated in the past.
    const all = (await db.collectionGroup("notifications").get()).docs.map((d) => d.data());
    const kinds = new Set(all.map((n) => n["type"]));
    for (const k of ["request_new", "day_accepted", "day_declined", "rider_removed", "rider_left", "series_cancelled", "series_ended"]) assert.ok(kinds.has(k), k);
    assert.ok(all.some((n) => n["type"] === "series_ended" && (n["createdAt"] as Timestamp).toMillis() < NOW.getTime()));
  });
});
