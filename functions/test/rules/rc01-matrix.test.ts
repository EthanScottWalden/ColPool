// RC-01 allow/deny matrix (#44). Every row is driven by the real handlers (postSeries, sendRequest,
// decideRequestDay, removeRiderDay, leaveRequest) and the close step, then read through the real
// Security Rules. Made-up data only.
import { after, before, describe, it } from "node:test";
import { assertFails, assertSucceeds, type RulesTestEnvironment } from "@firebase/rules-unit-testing";
import { doc, getDoc, setLogLevel } from "firebase/firestore";
import { createPostSeriesHandler } from "../../src/postSeries.ts";
import { createRoutePreviewHandler } from "../../src/routePreview.ts";
import { FakeRoutesClient } from "../../src/routePreview/routesClient.ts";
import { CAMPUS_POINT_SEED } from "../../src/shared/schema/campusPoints.ts";
import { COLLECTIONS } from "../../src/shared/schema/collections.ts";
import { requestId } from "../../src/shared/schema/request.ts";
import type { SeriesInput } from "../../src/shared/schema/series.ts";
import type { Weekday } from "../../src/shared/schema/weekday.ts";
import { closeSeries, type CloseKind } from "../../src/shared/seats/index.ts";
import { createRulesEnv } from "../helpers/rulesEnv.ts";
import { db, decide, leave, NOW, remove, req, send, silent, student, type Auth } from "../helpers/seats.ts";

setLogLevel("silent");
type S = NonNullable<Auth>;
const rid = requestId;
const post = createPostSeriesHandler({ db, now: () => NOW, logger: silent });
const preview = createRoutePreviewHandler({ db, routesClient: new FakeRoutesClient(), now: () => NOW, logger: silent });
const leg = (departTime: string) => ({ departTime, campusPointId: "yeager-center", stops: [] });
const PICKUP = { text: "1 Pickup Way, Riverside, CA", placeId: "test-pickup", lat: 33.9, lng: -117.4 };

let env: RulesTestEnvironment;
before(async () => {
  env = await createRulesEnv();
  for (const p of CAMPUS_POINT_SEED) {
    const { id, ...rest } = p;
    await db.collection(COLLECTIONS.campusPoints).doc(id).set(rest);
  }
});
after(async () => {
  await env.cleanup();
});

/** Posts a real series through reviewRoute + postSeries. */
async function postReal(host: S, o: { weekdays?: Weekday[]; maxRiders?: number } = {}): Promise<string> {
  const weekdays = o.weekdays ?? (["mon", "wed"] as Weekday[]);
  const input: SeriesInput = {
    pickupSpot: PICKUP, startDate: "2026-11-23", endDate: "2026-12-18", priceDollars: 5, vehicle: "Test Car",
    maxRiders: o.maxRiders ?? 3, weekdays,
    days: Object.fromEntries(weekdays.map((w) => [w, { toCampus: leg("07:30"), fromCampus: leg("12:00") }])),
  };
  const { draftId } = await preview(req(host, { series: input }));
  return (await post(req(host, { draftId, series: input }))).seriesId;
}
const ask = (r: S, id: string, weekdays: Weekday[]) => send(req(r, { seriesId: id, weekdays }));
const accept = (host: S, id: string, r: S, weekday: Weekday) => decide(req(host, { requestId: rid(id, r.uid), weekday, decision: "accept" }));
const declineDay = (host: S, id: string, r: S, weekday: Weekday) => decide(req(host, { requestId: rid(id, r.uid), weekday, decision: "decline" }));
const leaveDay = (r: S, id: string, weekday: Weekday) => leave(req(r, { seriesId: id, target: { weekday, action: "leave" } }));
const withdrawDay = (r: S, id: string, weekday: Weekday) => leave(req(r, { seriesId: id, target: { weekday, action: "withdraw" } }));
const removeDay = (host: S, id: string, r: S, weekday: Weekday) => remove(req(host, { requestId: rid(id, r.uid), weekday }));
const close = (id: string, kind: CloseKind) => closeSeries(db, id, kind, NOW);
const KINDS: CloseKind[] = ["cancel", "end"];

const as = (u: S) => env.authenticatedContext(u.uid).firestore();
/** `viewer` reads `owner`'s profile through the Rules. */
const seeProfile = (viewer: S, owner: S, allowed: boolean) =>
  (allowed ? assertSucceeds : assertFails)(getDoc(doc(as(viewer), "profiles", owner.uid)));
const both = async (a: S, b: S, allowed: boolean) => { await seeProfile(a, b, allowed); await seeProfile(b, a, allowed); };
const seeRoster = (viewer: S, id: string, wd: Weekday, allowed: boolean) =>
  (allowed ? assertSucceeds : assertFails)(getDoc(doc(as(viewer), "series", id, "rosters", wd)));
const seeRequest = (viewer: S, id: string, rider: S, allowed: boolean) =>
  (allowed ? assertSucceeds : assertFails)(getDoc(doc(as(viewer), "requests", rid(id, rider.uid))));

describe("RC-01 matrix", () => {
  it("post a series: any student sees the host; after close, only while another series is active", async () => {
    for (const kind of KINDS) {
      const host = await student("Hosty");
      const stranger = await student("Stranger");
      const id = await postReal(host);
      await seeProfile(stranger, host, true);
      await close(id, kind);
      await seeProfile(stranger, host, false);

      const host2 = await student("Hosty");
      const a = await postReal(host2, { weekdays: ["mon"] });
      const b = await postReal(host2, { weekdays: ["wed"] });
      await seeProfile(stranger, host2, true);
      await close(a, kind);
      await seeProfile(stranger, host2, true);
      await close(b, kind);
      await seeProfile(stranger, host2, false);
    }
  });

  it("send a request: host and requester see each other", async () => {
    const host = await student(); const r = await student();
    const id = await postReal(host);
    await seeProfile(r, host, true); // case 1 already
    await ask(r, id, ["mon"]);
    await seeProfile(host, r, true);
    await seeProfile(r, host, true);
    await seeRequest(r, id, r, true);
    await seeRequest(host, id, r, true);
  });

  it("decline: the last pending day denies, one of two keeps access", async () => {
    const host = await student(); const r = await student(); const q = await student();
    const id = await postReal(host);
    await ask(r, id, ["mon", "wed"]);
    await ask(q, id, ["mon"]);
    await declineDay(host, id, r, "mon");
    await both(host, r, true);
    await declineDay(host, id, r, "wed");
    await seeProfile(host, r, false);
    await seeProfile(r, host, true); // case 1 only: the host's profile stays visible while the series is active
    // r no longer has req: access to the host through the request; host loses r completely
    await declineDay(host, id, q, "mon");
    await seeProfile(host, q, false);
  });

  it("auto-decline: full denies the loser; conflict denies against that series' host", async () => {
    const host = await student(); const x = await student(); const y = await student();
    const id = await postReal(host, { maxRiders: 1, weekdays: ["mon"] });
    await ask(x, id, ["mon"]); await ask(y, id, ["mon"]);
    await accept(host, id, x, "mon");
    await both(host, x, true);
    await seeProfile(host, y, false); // y was auto-declined (full)

    const hostA = await student(); const hostB = await student(); const rider = await student();
    const a = await postReal(hostA, { weekdays: ["wed"] });
    const b = await postReal(hostB, { weekdays: ["wed"] });
    await ask(rider, a, ["wed"]); await ask(rider, b, ["wed"]);
    await both(hostA, rider, true);
    await accept(hostB, b, rider, "wed");
    await seeProfile(hostA, rider, false); // series A's pending wed was auto-declined (conflict)
    await both(hostB, rider, true);
  });

  it("withdraw, leave and remove each deny; leaving one day while another is accepted keeps access", async () => {
    const host = await student(); const w = await student(); const l = await student(); const m = await student(); const two = await student();
    const id = await postReal(host, { maxRiders: 4 });
    for (const r of [w, l, m, two]) await ask(r, id, r === two ? ["mon", "wed"] : ["mon"]);
    await accept(host, id, l, "mon"); await accept(host, id, m, "mon");
    await accept(host, id, two, "mon"); await accept(host, id, two, "wed");

    // Access exists before each change, so each deny below can't pass trivially.
    for (const r of [w, l, m, two]) await both(host, r, true);
    await both(l, m, true);
    await withdrawDay(w, id, "mon");
    await seeProfile(host, w, false);
    await leaveDay(l, id, "mon");
    await seeProfile(host, l, false);
    await removeDay(host, id, m, "mon");
    await seeProfile(host, m, false);
    await seeProfile(l, m, false);

    await leaveDay(two, id, "mon");
    await both(host, two, true); // wed is still accepted
    await removeDay(host, id, two, "wed");
    await seeProfile(host, two, false);
  });

  it("accept: same-weekday riders see each other, other weekdays do not; either leaving denies", async () => {
    const host = await student(); const a = await student(); const b = await student(); const c = await student();
    const id = await postReal(host, { maxRiders: 4 });
    await ask(a, id, ["mon"]); await ask(b, id, ["mon"]); await ask(c, id, ["wed"]);
    await accept(host, id, a, "mon"); await accept(host, id, b, "mon"); await accept(host, id, c, "wed");
    await both(a, b, true);
    await both(a, c, false);
    await both(b, c, false);
    await leaveDay(a, id, "mon");
    await both(a, b, false);
    const d = await student(); const e = await student();
    await ask(d, id, ["wed"]); await ask(e, id, ["wed"]);
    await accept(host, id, d, "wed"); await accept(host, id, e, "wed");
    await both(d, e, true);
    await removeDay(host, id, e, "wed");
    await both(d, e, false);
  });

  it("cancel or end: pending and accepted riders and co-riders all lose access", async () => {
    for (const kind of KINDS) {
      const host = await student(); const a = await student(); const b = await student(); const p = await student();
      const id = await postReal(host, { maxRiders: 4 });
      await ask(a, id, ["mon"]); await ask(b, id, ["mon"]); await ask(p, id, ["mon", "wed"]);
      await accept(host, id, a, "mon"); await accept(host, id, b, "mon");
      await both(a, b, true); await both(host, a, true); await both(host, p, true);
      await seeRoster(a, id, "mon", true);
      await close(id, kind);
      for (const r of [a, b, p]) await both(host, r, false);
      await both(a, b, false);
      await seeRoster(a, id, "mon", false);
      await seeRoster(host, id, "mon", false);
    }
  });

  it("co-riders in two series keep seeing each other when one series closes", async () => {
    const h1 = await student(); const h2 = await student(); const a = await student(); const b = await student();
    const s1 = await postReal(h1, { weekdays: ["mon"] });
    const s2 = await postReal(h2, { weekdays: ["wed"] });
    for (const [id, wd] of [[s1, "mon"], [s2, "wed"]] as const) {
      await ask(a, id, [wd]); await ask(b, id, [wd]);
      await accept(id === s1 ? h1 : h2, id, a, wd); await accept(id === s1 ? h1 : h2, id, b, wd);
    }
    await both(a, b, true);
    await close(s1, "cancel");
    await both(a, b, true);
    await both(h1, a, false);
    await both(h2, a, true);
    await close(s2, "end");
    await both(a, b, false);
  });

  it("rosters: a leave, a remove or a close denies the read", async () => {
    const host = await student(); const a = await student(); const b = await student(); const c = await student();
    const id = await postReal(host, { maxRiders: 4 });
    for (const r of [a, b, c]) { await ask(r, id, ["mon"]); await accept(host, id, r, "mon"); }
    await seeRoster(a, id, "mon", true); await seeRoster(b, id, "mon", true); await seeRoster(c, id, "mon", true);
    await seeRoster(a, id, "wed", false);
    await leaveDay(a, id, "mon");
    await seeRoster(a, id, "mon", false);
    await removeDay(host, id, b, "mon");
    await seeRoster(b, id, "mon", false);
    await seeRoster(c, id, "mon", true);
    await close(id, "end");
    await seeRoster(c, id, "mon", false);
    await seeRoster(host, id, "mon", false);
  });

  it("requests: a co-rider cannot read another rider's request; a rider reads their own after a cancel", async () => {
    const host = await student(); const a = await student(); const b = await student();
    const id = await postReal(host, { maxRiders: 3 });
    for (const r of [a, b]) { await ask(r, id, ["mon"]); await accept(host, id, r, "mon"); }
    await seeRequest(a, id, b, false);
    await seeRequest(b, id, a, false);
    await seeRequest(a, id, a, true);
    await close(id, "cancel");
    await seeRequest(a, id, b, false);
    await seeRequest(a, id, a, true);
    await seeRequest(host, id, a, true);
  });

  it("every row: institution and unconsented callers are denied, and a user always reads their own profile", async () => {
    const host = await student(); const a = await student();
    const id = await postReal(host);
    await ask(a, id, ["mon"]); await accept(host, id, a, "mon");
    const inst = await student("Staff");
    const noConsent: S = { uid: `dd-noconsent-${Date.now()}`, token: {} as never, rawToken: "x" };
    await db.collection(COLLECTIONS.profiles).doc(noConsent.uid).set({ firstName: "No", lastName: "Consent" });
    // Give both accounts every kind of access the host's profile can carry.
    await db.doc(`profileAccess/${host.uid}`).set(
      { viewers: { [inst.uid]: { [`req:${id}`]: true }, [noConsent.uid]: { [`req:${id}`]: true } } }, { merge: true },
    );
    await seeProfile(a, host, true);
    await assertFails(getDoc(doc(env.authenticatedContext(inst.uid, { institution: true }).firestore(), "profiles", host.uid)));
    await assertFails(getDoc(doc(env.authenticatedContext(noConsent.uid).firestore(), "profiles", host.uid)));
    await assertFails(getDoc(doc(env.unauthenticatedContext().firestore(), "profiles", host.uid)));
    await close(id, "cancel");
    await seeProfile(host, host, true);
    await seeProfile(a, a, true);
    await assertFails(getDoc(doc(env.authenticatedContext(inst.uid, { institution: true }).firestore(), "profiles", a.uid)));
    await assertSucceeds(getDoc(doc(env.authenticatedContext(a.uid).firestore(), "requests", rid(id, a.uid))));
  });
});
