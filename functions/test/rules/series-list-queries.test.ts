import { after, before, beforeEach, describe, it } from "node:test";
import assert from "node:assert/strict";
import { assertSucceeds } from "@firebase/rules-unit-testing";
import type { RulesTestEnvironment } from "@firebase/rules-unit-testing";
import { collection, doc, getDocs, query, setDoc, setLogLevel, where } from "firebase/firestore";
import { createRulesEnv } from "../helpers/rulesEnv.ts";
import { authedStudent, hostStudent, institutionUser, rulesContext, type Persona } from "../helpers/personas.ts";
import { seedBase } from "../helpers/rulesSeed.ts";

setLogLevel("silent");

/**
 * #232: the two queries the Android app runs to list series, run as a student against the emulator with the real Rules
 * and indexes. Search is `FirebaseSearchBackend.searchSeries` (status == active, openWeekdays array-contains-any), the Hosting
 * list is `FirebaseSeriesBackend.observeHostedSeries` (hostId == me, status == active); both are mirrored here exactly.
 * Fixed data; the cancelled and ended series deliberately keep a stale open weekday, so only the status filter can hide them.
 */
const HOST = hostStudent();
const place = { text: "1 Test Way, Riverside, CA", placeId: "test-place-1", lat: 33.93, lng: -117.4 };
const route = { legs: [{ meters: 1000, durationSec: 120 }], totalMeters: 1000, totalDurationSec: 120, times: [{ departMin: 450 }, { arriveMin: 452 }] };
const leg = { departTime: "07:30", campusPointId: "cp1", stops: [], route };

function series(status: string, startDate: string, endDate: string): Record<string, unknown> {
  return {
    hostId: HOST.uid,
    status,
    pickupSpot: place,
    startDate,
    endDate,
    priceDollars: 5,
    vehicle: "Test Car",
    maxRiders: 3,
    weekdays: ["mon"],
    days: { mon: { toCampus: leg, fromCampus: leg } },
    openSeats: { mon: 3 },
    openWeekdays: ["mon"],
    lastDepartureAt: { mon: new Date(`${endDate}T14:30:00Z`) },
    inputHash: "0".repeat(64),
    postedAt: new Date("2026-02-01T00:00:00Z"),
  };
}

describe("search and Hosting list queries leave out cancelled and ended series (#232)", () => {
  let env: RulesTestEnvironment;
  before(async () => {
    env = await createRulesEnv();
  });
  after(async () => {
    await env.cleanup();
  });
  beforeEach(async () => {
    await env.clearFirestore();
    await seedBase(env, [institutionUser()]);
    await env.withSecurityRulesDisabled(async (ctx) => {
      const db = ctx.firestore();
      await setDoc(doc(db, "series", "live"), series("active", "2026-03-02", "2026-03-30"));
      await setDoc(doc(db, "series", "cancelled"), series("cancelled", "2026-03-02", "2026-03-30"));
      await setDoc(doc(db, "series", "ended"), series("ended", "2026-01-05", "2026-02-27"));
    });
  });

  const dbOf = (p: Persona) => rulesContext(env, p).firestore();

  async function ids(p: Persona, ...constraints: Parameters<typeof where>[]): Promise<string[]> {
    const q = query(collection(dbOf(p), "series"), ...constraints.map((c) => where(...c)));
    const snap = await assertSucceeds(getDocs(q));
    return snap.docs.map((d) => d.id).sort();
  }

  it("search returns only the active series, not the cancelled or the ended one", async () => {
    const got = await ids(authedStudent(), ["status", "==", "active"], ["openWeekdays", "array-contains-any", ["mon", "tue"]]);
    assert.deepEqual(got, ["live"]);
  });

  it("the host's Hosting list returns only the active series, not the cancelled or the ended one", async () => {
    const got = await ids(HOST, ["hostId", "==", HOST.uid as string], ["status", "==", "active"]);
    assert.deepEqual(got, ["live"]);
  });

  it("once the only active series is cancelled or ended, both lists are empty", async () => {
    await env.withSecurityRulesDisabled(async (ctx) => {
      await setDoc(doc(ctx.firestore(), "series", "live"), series("cancelled", "2026-03-02", "2026-03-30"));
    });
    assert.deepEqual(await ids(authedStudent(), ["status", "==", "active"], ["openWeekdays", "array-contains-any", ["mon"]]), []);
    assert.deepEqual(await ids(HOST, ["hostId", "==", HOST.uid as string], ["status", "==", "active"]), []);
  });
});
