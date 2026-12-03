// Emulator tests for exportTrips (#32, ADR 0018). Fixed clock, made-up data only.
import { beforeEach, describe, it } from "node:test";
import assert from "node:assert/strict";
import { getFirestore, Timestamp } from "firebase-admin/firestore";
import type { CallableRequest } from "firebase-functions/v2/https";
import { adminApp } from "../../src/admin.ts";
import { createExportTripsHandler, csvField } from "../../src/exportTrips.ts";

const db = getFirestore(adminApp());
// Monday 2026-11-23 12:00 PST.
const NOW = new Date("2026-11-23T20:00:00Z");
const lines: string[] = [];
const logger = { info: (m: string, d?: object) => lines.push(m + JSON.stringify(d ?? {})), error: (m: string, d?: object) => lines.push(m + JSON.stringify(d ?? {})) };
const exportTrips = createExportTripsHandler({ db, now: () => NOW, logger });

const ts = (iso: string) => Timestamp.fromDate(new Date(iso));
const call = (data: unknown, auth: CallableRequest["auth"] | undefined): CallableRequest<unknown> =>
  ({ data, auth, rawRequest: {} as CallableRequest["rawRequest"], acceptsStreaming: false }) as CallableRequest<unknown>;
const inst = { uid: "inst-1", token: { institution: true } as never, rawToken: "x" };
const run = (from: string, to: string) => exportTrips(call({ from, to }, inst));

const STARTING_ADDRESS = "9999 Secret Starting Lane";
const BOM = "﻿";
const EARLY = "2026-10-20T00:00:00Z";
// 5 miles each way, so every round trip is exactly 10.0 miles.
const MILE5 = 5 * 1609.344;

const leg = (departTime: string, meters: number) => ({ departTime, campusPointId: "c", stops: [], route: { legs: [], totalMeters: meters, totalDurationSec: 0, times: [] } });

async function person(uid: string, first: string, last: string, email: string) {
  await db.collection("profiles").doc(uid).set({ firstName: first, lastName: last });
  await db.collection("users").doc(uid).set({ email, createdAt: Timestamp.now() });
  await db.collection("privateDetails").doc(uid).set({ startingAddress: { text: STARTING_ADDRESS, placeId: "p", lat: 1, lng: 2 } });
}

async function series(id: string, hostId: string, o: { weekdays?: string[]; start?: string; end?: string; depart?: string; spot?: string; extra?: Record<string, unknown>; toMeters?: number; fromMeters?: number } = {}) {
  const weekdays = o.weekdays ?? ["mon", "wed"];
  const days: Record<string, unknown> = {};
  for (const w of weekdays) days[w] = { toCampus: leg(o.depart ?? "07:30", o.toMeters ?? MILE5), fromCampus: leg("16:00", o.fromMeters ?? MILE5) };
  await db.collection("series").doc(id).set({
    hostId, status: "active", pickupSpot: { text: o.spot ?? "Main Gate", placeId: "pp", lat: 3, lng: 4 },
    startDate: o.start ?? "2026-11-02", endDate: o.end ?? "2026-11-25", priceDollars: 5, vehicle: "car", maxRiders: 3,
    weekdays, days, ...o.extra,
  });
}
async function rider(seriesId: string, hostId: string, riderId: string, days: Record<string, { acceptedAt?: string; leftAt?: string }>) {
  const out: Record<string, unknown> = {};
  for (const [w, s] of Object.entries(days)) {
    out[w] = { status: "accepted", ...(s.acceptedAt ? { acceptedAt: ts(s.acceptedAt) } : {}), ...(s.leftAt ? { leftAt: ts(s.leftAt) } : {}) };
  }
  await db.collection("requests").doc(`${seriesId}_${riderId}`).set({ seriesId, riderId, hostId, weekdays: Object.keys(out), days: out, createdAt: ts("2026-10-01T00:00:00Z") });
}

/** Tiny parser for our always-quoted CSV: rows of fields (the BOM and the final CRLF removed). */
function parse(csv: string): string[][] {
  assert.ok(csv.startsWith(BOM) && csv.endsWith("\r\n"));
  return csv.slice(1, -2).split("\r\n").map((l) => {
    assert.ok(l.startsWith('"') && l.endsWith('"'));
    return l.slice(1, -1).split('","').map((f) => f.replace(/""/g, '"'));
  });
}

const SA = "SeriesAAAAAAAAAAAAAA";
const SB = "SeriesBBBBBBBBBBBBBB";
const clean = async () => {
  for (const c of ["series", "requests", "profiles", "users", "privateDetails"]) await db.recursiveDelete(db.collection(c));
};

beforeEach(async () => {
  lines.length = 0;
  await clean();
});

describe("exportTrips: access and input", () => {
  it("refuses a call with no sign-in", async () => {
    await assert.rejects(exportTrips(call({ from: "2026-11-02", to: "2026-11-15" }, undefined)), (e: { code?: string }) => e.code === "unauthenticated");
  });
  it("refuses a student", async () => {
    await assert.rejects(
      exportTrips(call({ from: "2026-11-02", to: "2026-11-15" }, { uid: "stu", token: {} as never, rawToken: "x" })),
      (e: { code?: string }) => e.code === "permission-denied",
    );
  });
  const invalid = async (data: unknown, reason: string) =>
    assert.rejects(exportTrips(call(data, inst)), (e: { code?: string; details?: { reason?: string } }) => e.code === "invalid-argument" && e.details?.reason === reason);
  it("refuses an end date after today (Pacific), accepts today", async () => {
    await invalid({ from: "2026-11-02", to: "2026-11-24" }, "range-end-after-today");
    await run("2026-11-02", "2026-11-23");
  });
  it("uses the Pacific date for today, not UTC", async () => {
    const late = createExportTripsHandler({ db, now: () => new Date("2026-11-24T05:00:00Z"), logger }); // 21:00 PST on 11-23
    await assert.rejects(late(call({ from: "2026-11-02", to: "2026-11-24" }, inst)), (e: { code?: string }) => e.code === "invalid-argument");
    await late(call({ from: "2026-11-02", to: "2026-11-23" }, inst));
  });
  it("refuses a start after the end", async () => {
    await invalid({ from: "2026-11-10", to: "2026-11-09" }, "range-start-after-end");
  });
  it("refuses malformed or impossible dates and missing input", async () => {
    for (const bad of ["11/02/2026", "2026-1-2", "2026-02-30", "2026-13-01", "", " 2026-11-02", "2026-11-02\n", 20261102, null]) {
      await invalid({ from: bad, to: "2026-11-15" }, "date-invalid");
      await invalid({ from: "2026-11-02", to: bad }, "date-invalid");
    }
    await invalid({}, "date-invalid");
    await invalid(undefined, "date-invalid");
  });
});

describe("exportTrips: output", () => {
  it("an empty range gives the notice and header only", async () => {
    const r = await run("2026-11-02", "2026-11-15");
    assert.equal(
      r.csv,
      BOM + '"ColPool export: scheduled trips, not verified trips. 11/02/2026 to 11/15/2026 (Pacific)"\r\n' +
        '"Student name","Email","Role","Host name","Pickup spot","Trip dates","Round trips","Estimated miles","Mile type"\r\n',
    );
    assert.equal(r.fileName, "colpool_export_2026-11-02_2026-11-15.csv");
    assert.deepEqual(r.summary, { rows: 0, students: 0, riderTrips: 0, passengerMiles: 0, vehicleMiles: 0 });
  });

  async function goldenScene() {
    await person("h1", "José", "Núñez", "jose.nunez@calbaptist.edu");
    await person("r1", "=cmd", "Smith, Jr.", "r1@calbaptist.edu");
    await person("r2", "Ana", 'O"Neil', "ana.oneil@calbaptist.edu");
    await series(SA, "h1", { spot: "Main St\nGate 2" });
    await rider(SA, "h1", "r1", { mon: { acceptedAt: EARLY }, wed: { acceptedAt: EARLY } });
    await rider(SA, "h1", "r2", { mon: { acceptedAt: EARLY } });
  }

  it("golden CSV, byte for byte", async () => {
    await goldenScene();
    const r = await run("2026-11-02", "2026-11-15");
    const head =
      BOM + '"ColPool export: scheduled trips, not verified trips. 11/02/2026 to 11/15/2026 (Pacific)"\r\n' +
      '"Student name","Email","Role","Host name","Pickup spot","Trip dates","Round trips","Estimated miles","Mile type"\r\n';
    const wk = (mon: string, wed: string) =>
      `"José Núñez","jose.nunez@calbaptist.edu","Host","José Núñez","Main St Gate 2","Mon ${mon}; Wed ${wed}","2","20.0","Vehicle miles"\r\n` +
      `"Ana O""Neil","ana.oneil@calbaptist.edu","Rider","José Núñez","Main St Gate 2","Mon ${mon}","1","10.0","Passenger miles"\r\n` +
      `"'=cmd Smith, Jr.","r1@calbaptist.edu","Rider","José Núñez","Main St Gate 2","Mon ${mon}; Wed ${wed}","2","20.0","Passenger miles"\r\n`;
    assert.equal(r.csv, head + wk("11/2", "11/4") + wk("11/9", "11/11"));
    assert.deepEqual(r.summary, { rows: 6, students: 3, riderTrips: 6, passengerMiles: 60, vehicleMiles: 40 });
  });

  it("never contains a starting address, logs hold counts only, no Maps host", async () => {
    await goldenScene();
    const r = await run("2026-11-02", "2026-11-15");
    assert.ok(!r.csv.includes(STARTING_ADDRESS) && !r.csv.includes("Secret"));
    const log = lines.join("\n");
    for (const s of ["Núñez", "cmd", "Smith", "calbaptist", STARTING_ADDRESS]) assert.ok(!log.includes(s));
    assert.match(log, /export-trips complete/);
  });

  it("summary equals the CSV rows", async () => {
    await goldenScene();
    await series(SB, "r2", { weekdays: ["tue"], toMeters: 1234, fromMeters: 4321 }); // odd meters to test rounding
    await rider(SB, "r2", "h1", { tue: { acceptedAt: EARLY } });
    const r = await run("2026-11-01", "2026-11-23");
    const rows = parse(r.csv).slice(2);
    const sum = (role: string, col: number) => rows.filter((x) => x[2] === role).reduce((a, x) => a + Number(x[col]), 0);
    assert.equal(r.summary.rows, rows.length);
    assert.equal(r.summary.students, new Set(rows.map((x) => x[1])).size);
    assert.equal(r.summary.riderTrips, sum("Rider", 6));
    assert.equal(Math.round(r.summary.passengerMiles * 10), Math.round(sum("Rider", 7) * 10));
    assert.equal(Math.round(r.summary.vehicleMiles * 10), Math.round(sum("Host", 7) * 10));
    assert.ok(rows.some((x) => x[7] === "3.5")); // 5555 m = 3.45 mi, rounds to 3.5
  });

  it("a range that starts mid-week counts only trips inside the range", async () => {
    await goldenScene();
    const r = await run("2026-11-04", "2026-11-09");
    const rows = parse(r.csv).slice(2);
    assert.deepEqual(rows.map((x) => [x[2], x[5], x[6]]), [
      ["Host", "Wed 11/4", "1"],
      ["Rider", "Wed 11/4", "1"],
      ["Host", "Mon 11/9", "1"],
      ["Rider", "Mon 11/9", "1"],
      ["Rider", "Mon 11/9", "1"],
    ]);
  });

  it("a cancelled series and a rider who left partway", async () => {
    await person("h1", "Hana", "Host", "h@calbaptist.edu");
    await person("r1", "Lee", "Leaver", "l@calbaptist.edu");
    await person("r2", "Stan", "Stays", "s@calbaptist.edu");
    // Cancelled after Mon 11/9's 07:30 PST departure (15:30Z), before Wed 11/11.
    await series(SA, "h1", { extra: { status: "cancelled", cancelledAt: ts("2026-11-09T20:00:00Z") } });
    await rider(SA, "h1", "r1", { mon: { acceptedAt: EARLY, leftAt: "2026-11-04T00:00:00Z" } }); // left before 11/9
    await rider(SA, "h1", "r2", { mon: { acceptedAt: EARLY }, wed: { acceptedAt: EARLY } });
    const rows = parse((await run("2026-11-01", "2026-11-23")).csv).slice(2);
    const by = (name: string) => rows.filter((x) => x[0] === name);
    assert.deepEqual(by("Lee Leaver").map((x) => x[5]), ["Mon 11/2"]);
    assert.deepEqual(by("Stan Stays").map((x) => x[5]), ["Mon 11/2; Wed 11/4", "Mon 11/9"]);
    assert.deepEqual(by("Hana Host").map((x) => x[5]), ["Mon 11/2; Wed 11/4", "Mon 11/9"]);
  });

  it("a host with riders on only some days lists only those dates", async () => {
    await person("h1", "Hana", "Host", "h@calbaptist.edu");
    await person("r1", "Ray", "Rider", "r@calbaptist.edu");
    await series(SA, "h1", { weekdays: ["mon", "wed", "fri"] });
    await rider(SA, "h1", "r1", { wed: { acceptedAt: EARLY } });
    const r = await run("2026-11-02", "2026-11-08");
    assert.deepEqual(parse(r.csv).slice(2).map((x) => [x[2], x[5]]), [["Host", "Wed 11/4"], ["Rider", "Wed 11/4"]]);
  });

  it("DST: 02:30 on 2026-03-08 is 10:30Z (spring forward)", async () => {
    await person("h1", "Hana", "Host", "h@calbaptist.edu");
    await person("r1", "Ann", "Before", "a@calbaptist.edu");
    await person("r2", "Ben", "After", "b@calbaptist.edu");
    await series(SA, "h1", { weekdays: ["sun"], start: "2026-03-01", end: "2026-03-15", depart: "02:30" });
    await rider(SA, "h1", "r1", { sun: { acceptedAt: "2026-03-08T10:15:00Z" } });
    await rider(SA, "h1", "r2", { sun: { acceptedAt: "2026-03-08T10:45:00Z" } });
    const rows = parse((await run("2026-03-01", "2026-03-15")).csv).slice(2);
    // Sun 3/8 belongs to the week of Mon 3/2, Sun 3/15 to the week of Mon 3/9; sorted by last name.
    assert.deepEqual(rows.map((x) => [x[0], x[5]]), [
      ["Ann Before", "Sun 3/8"], ["Hana Host", "Sun 3/8"],
      ["Ben After", "Sun 3/15"], ["Ann Before", "Sun 3/15"], ["Hana Host", "Sun 3/15"],
    ]);
  });

  it("DST: 01:30 on 2026-11-01 is the earlier 08:30Z (fall back)", async () => {
    await person("h1", "Hana", "Host", "h@calbaptist.edu");
    await person("r1", "Ann", "Before", "a@calbaptist.edu");
    await person("r2", "Ben", "After", "b@calbaptist.edu");
    await series(SA, "h1", { weekdays: ["sun"], start: "2026-10-25", end: "2026-11-01", depart: "01:30" });
    await rider(SA, "h1", "r1", { sun: { acceptedAt: "2026-11-01T08:15:00Z" } });
    await rider(SA, "h1", "r2", { sun: { acceptedAt: "2026-11-01T08:45:00Z" } }); // before the later 01:30 PST, after the PDT one
    const rows = parse((await run("2026-10-25", "2026-11-01")).csv).slice(2);
    assert.deepEqual(rows.map((x) => [x[0], x[5]]), [["Ann Before", "Sun 11/1"], ["Hana Host", "Sun 11/1"]]);
  });
});

describe("csvField", () => {
  it("quotes, doubles quotes, replaces control characters, defuses formulas", () => {
    assert.equal(csvField('a"b'), '"a""b"');
    assert.equal(csvField("a\r\nb\u0000c\td"), '"a  b c d"');
    for (const s of ["=1", "+1", "-1", "@x", "\tx", "\rx"]) assert.equal(csvField(s), `"'${s.replace(/[\t\r]/, " ")}"`);
    assert.equal(csvField("ok-1"), '"ok-1"');
    // A trigger hidden behind leading whitespace or a line break is still caught.
    for (const s of ["\n=1+1", " =1", "\r\n@x", "  -2"]) assert.equal(csvField(s), `"'${s.replace(/[\r\n]/g, " ")}"`);
  });
});
