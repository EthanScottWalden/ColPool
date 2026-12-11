// Shared fixtures for the decideRequestDay emulator tests (#40). Made-up data only.
import assert from "node:assert/strict";
import type { CallableRequest } from "firebase-functions/v2/https";
import { FieldValue, getFirestore, Timestamp } from "firebase-admin/firestore";
import { adminApp } from "../../src/admin.ts";
import { createDecideRequestDayHandler } from "../../src/decideRequestDay.ts";
import { createLeaveRequestHandler } from "../../src/leaveRequest.ts";
import { createRemoveRiderDayHandler } from "../../src/removeRiderDay.ts";
import { createSendRequestHandler } from "../../src/sendRequest.ts";
import { COLLECTIONS } from "../../src/shared/schema/collections.ts";
import { scheduleEntryKey } from "../../src/shared/schema/keys.ts";
import { requestId } from "../../src/shared/schema/request.ts";
import type { Weekday } from "../../src/shared/schema/weekday.ts";

export const db = getFirestore(adminApp());
// Fixed clock: Monday 2026-11-23 12:00 PST.
export const NOW = new Date("2026-11-23T20:00:00Z");
export const silent = { info() {}, error() {} };
export const send = createSendRequestHandler({ db, now: () => NOW, logger: silent });
export const decideWith = (o: { afterReads?: () => Promise<void>; logger?: { info(m: string, d?: Record<string, unknown>): void; error(m: string, d?: Record<string, unknown>): void } } = {}) =>
  createDecideRequestDayHandler({ db, now: () => NOW, logger: o.logger ?? silent, afterReads: o.afterReads });
export const decide = decideWith();
type Log = { info(m: string, d?: Record<string, unknown>): void; error(m: string, d?: Record<string, unknown>): void };
export const removeWith = (o: { logger?: Log; afterReads?: () => Promise<void> } = {}) =>
  createRemoveRiderDayHandler({ db, now: () => NOW, logger: o.logger ?? silent, afterReads: o.afterReads });
export const leaveWith = (o: { logger?: Log; afterReads?: () => Promise<void> } = {}) =>
  createLeaveRequestHandler({ db, now: () => NOW, logger: o.logger ?? silent, afterReads: o.afterReads });
export const remove = removeWith();
export const leave = leaveWith();

export type Auth = CallableRequest<unknown>["auth"];
let n = 0;
export const nextId = (prefix: string) => `${prefix}${Date.now()}x${n++}`;
// Series ids must be 20 alphanumerics.
export const seriesIdOf = () => (String(Date.now()) + String(n++).padStart(7, "0") + "abcdefghijklmnopqrst").slice(0, 20);

export async function student(first = "Test"): Promise<NonNullable<Auth>> {
  const uid = nextId("dd-");
  await db.collection(COLLECTIONS.consents).doc(uid).set({ agreedAt: Timestamp.now() });
  await db.collection(COLLECTIONS.profiles).doc(uid).set({ firstName: first, lastName: "Person" });
  return { uid, token: {} as never, rawToken: "x" };
}
export const req = (auth: Auth, data: unknown): CallableRequest<unknown> => ({
  data, auth, rawRequest: {} as CallableRequest["rawRequest"], acceptsStreaming: false,
});

export async function rejects(p: Promise<unknown>, code: string, reason?: string): Promise<void> {
  await assert.rejects(p, (e: { code?: string; details?: { reason?: string } }) => {
    assert.equal(e.code, code);
    if (reason !== undefined) assert.equal(e.details?.reason, reason);
    return true;
  });
}

export interface SeriesOpts {
  status?: string;
  weekdays?: Weekday[];
  maxRiders?: number;
  openSeats?: Partial<Record<Weekday, number>>;
  lastDepartureAt?: Partial<Record<Weekday, string>>;
  startDate?: string;
  endDate?: string;
}
export async function postedSeries(hostUid: string, o: SeriesOpts = {}): Promise<string> {
  const id = seriesIdOf();
  const weekdays = o.weekdays ?? ["mon", "wed"];
  const maxRiders = o.maxRiders ?? 2;
  const openSeats: Record<string, number> = {};
  const last: Record<string, Timestamp> = {};
  for (const wd of weekdays) {
    openSeats[wd] = o.openSeats?.[wd] ?? maxRiders;
    last[wd] = Timestamp.fromDate(new Date(o.lastDepartureAt?.[wd] ?? "2026-12-16T16:00:00Z"));
  }
  await db.collection(COLLECTIONS.series).doc(id).set({
    hostId: hostUid, status: o.status ?? "active", pickupSpot: { text: "1 Pickup Way", placeId: "p", lat: 1, lng: 2 },
    startDate: o.startDate ?? "2026-11-16", endDate: o.endDate ?? "2026-12-18", priceDollars: 5, vehicle: "Car", maxRiders,
    weekdays, days: {}, openSeats, openWeekdays: weekdays.filter((w) => openSeats[w]! > 0), lastDepartureAt: last,
  });
  return id;
}

/** An already accepted rider (request, schedule entry and roster), without going through the callables. */
export async function seedAccepted(seriesId: string, hostId: string, riderId: string, wd: Weekday, dates = ["2026-11-16", "2026-12-18"]): Promise<void> {
  await db.collection(COLLECTIONS.requests).doc(requestId(seriesId, riderId)).set({
    seriesId, riderId, hostId, weekdays: [wd], days: { [wd]: { status: "accepted", acceptedAt: Timestamp.now() } }, createdAt: Timestamp.now(),
  });
  await db.collection(COLLECTIONS.schedules).doc(riderId).set({
    entries: { [scheduleEntryKey(seriesId, wd)]: { seriesId, weekday: wd, role: "rider", state: "accepted", startDate: dates[0], endDate: dates[1] } },
  }, { merge: true });
  await db.collection(COLLECTIONS.series).doc(seriesId).collection("rosters").doc(wd).set({
    hostId, riderIds: FieldValue.arrayUnion(riderId),
  }, { merge: true });
}

export const snap = async (path: string) => (await db.doc(path).get()).data() as any;
export const notifs = async (uid: string) =>
  (await db.collection(`users/${uid}/notifications`).get()).docs.map((d) => ({ id: d.id, ...(d.data() as any) }));

/** The invariants every seat change must keep (ADR 0013). */
export async function assertSeatInvariants(seriesId: string, opts: { closed?: boolean } = {}): Promise<void> {
  const s = await snap(`series/${seriesId}`);
  const weekdays = s.weekdays as Weekday[];
  const rosters = new Map<Weekday, string[]>();
  for (const wd of weekdays) rosters.set(wd, (await snap(`series/${seriesId}/rosters/${wd}`))?.riderIds ?? []);
  for (const wd of weekdays) {
    const ids = rosters.get(wd)!;
    assert.ok(ids.length <= 6, "roster over cap");
    assert.equal(new Set(ids).size, ids.length, "duplicate rider on roster");
    assert.equal(s.openSeats[wd], s.maxRiders - ids.length, `openSeats ${wd}`);
  }
  // A cancelled or ended series leaves search (openWeekdays empty); seats and rosters stay as they were.
  assert.deepEqual(s.openWeekdays, opts.closed ? [] : weekdays.filter((w) => s.openSeats[w] > 0), "openWeekdays");
  const reqs = await db.collection(COLLECTIONS.requests).where("seriesId", "==", seriesId).get();
  for (const d of reqs.docs) {
    const r = d.data() as any;
    const sched = await snap(`schedules/${r.riderId}`);
    for (const wd of Object.keys(r.days) as Weekday[]) {
      const status = r.days[wd].status as string;
      const entry = sched?.entries?.[scheduleEntryKey(seriesId, wd)];
      assert.equal(rosters.get(wd)!.includes(r.riderId), status === "accepted", `roster vs ${status} ${wd}`);
      // A closed series deletes every schedule entry, accepted days included (ADR 0015).
      if (opts.closed) assert.equal(entry, undefined, `entry left after close for ${status}`);
      else if (status === "accepted") assert.equal(entry?.state, "accepted");
      else if (status === "pending") assert.equal(entry?.state, "pending");
      else assert.equal(entry, undefined, `entry left for ${status}`);
    }
  }
}
