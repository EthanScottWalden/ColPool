// Emulator tests for cancelSeries (#46, ADR 0016). Made-up data only.
import { beforeEach, describe, it } from "node:test";
import assert from "node:assert/strict";
import { HttpsError } from "firebase-functions/v2/https";
import { createCancelSeriesHandler, type CancelSeriesDeps } from "../../src/cancelSeries.ts";
import { createEndSeriesHandler } from "../../src/endSeries.ts";
import { requestId } from "../../src/shared/schema/request.ts";
import { closeSeries } from "../../src/shared/seats/index.ts";
import { db, decide, NOW, notifs, postedSeries, rejects, req, seriesIdOf, send, silent, snap, student } from "../helpers/seats.ts";

const rid = requestId;
const lines: string[] = [];
const logger = { info: (m: string, d?: object) => lines.push(m + JSON.stringify(d ?? {})), error: (m: string, d?: object) => lines.push(m + JSON.stringify(d ?? {})) };
const cancelWith = (o: Partial<CancelSeriesDeps> = {}) => createCancelSeriesHandler({ db, now: () => NOW, logger, ...o });
const cancel = cancelWith();
const count = async (uid: string, type: string) => (await notifs(uid)).filter((n) => n.type === type).length;
const crash = async () => { throw new Error("simulated crash"); };
const staged = { maxTxWrites: 5, chunkWrites: 8 };

/** Host, one accepted rider (mon), one pending-only rider (mon + wed). */
async function scene() {
  const host = await student("Hosty");
  const id = await postedSeries(host.uid, { weekdays: ["mon", "wed"], maxRiders: 4 });
  const acc = await student("Acc");
  await send(req(acc, { seriesId: id, weekdays: ["mon"] }));
  await decide(req(host, { requestId: rid(id, acc.uid), weekday: "mon", decision: "accept" }));
  const pen = await student("Pen");
  await send(req(pen, { seriesId: id, weekdays: ["mon", "wed"] }));
  return { host, id, acc, pen };
}
const errOf = async (p: Promise<unknown>) => { try { await p; } catch (e) { return e as HttpsError; } throw new Error("did not throw"); };

beforeEach(async () => {
  lines.length = 0;
  await db.recursiveDelete(db.collection("series"));
});

describe("cancelSeries", () => {
  it("the host cancels: closed, one series_cancelled per rider (pending-only included), none to the host", async () => {
    const w = await scene();
    assert.deepEqual(await cancel(req(w.host, { seriesId: w.id })), {});
    const s = await snap(`series/${w.id}`);
    assert.equal(s.status, "cancelled");
    assert.ok(s.cancelledAt);
    assert.equal((await snap(`requests/${rid(w.id, w.pen.uid)}`)).days.mon.status, "declined");
    assert.equal((await snap(`requests/${rid(w.id, w.acc.uid)}`)).days.mon.status, "accepted");
    for (const u of [w.acc.uid, w.pen.uid]) assert.equal(await count(u, "series_cancelled"), 1);
    assert.equal(await count(w.host.uid, "series_cancelled"), 0);
  });

  it("a stranger and a missing id get identical answers", async () => {
    const w = await scene();
    const stranger = await student("Stranger");
    const a = await errOf(cancel(req(stranger, { seriesId: w.id })));
    const b = await errOf(cancel(req(stranger, { seriesId: seriesIdOf() })));
    assert.equal(a.code, "not-found");
    assert.equal(a.message, "Series not found.");
    assert.deepEqual([a.code, a.message, a.details], [b.code, b.message, b.details]);
    assert.equal((await snap(`series/${w.id}`)).status, "active");
  });

  it("refuses a bad id", async () => {
    const host = await student("Hosty");
    await rejects(cancel(req(host, { seriesId: "!" })), "invalid-argument", "series-id-invalid");
    await rejects(cancel(req(host, {})), "invalid-argument", "series-id-invalid");
  });

  it("a repeat cancel succeeds and sends nothing new", async () => {
    const w = await scene();
    await cancel(req(w.host, { seriesId: w.id }));
    assert.deepEqual(await cancel(req(w.host, { seriesId: w.id })), {});
    assert.equal(await count(w.pen.uid, "series_cancelled"), 1);
  });

  it("an ended series gets series-not-active", async () => {
    const w = await scene();
    await closeSeries(db, w.id, "end", NOW);
    await rejects(cancel(req(w.host, { seriesId: w.id })), "failed-precondition", "series-not-active");
  });

  it("losing the race to the nightly end maps to series-not-active", async () => {
    const w = await scene();
    const raced = cancelWith({ afterRead: async () => { await closeSeries(db, w.id, "end", NOW); } });
    await rejects(raced(req(w.host, { seriesId: w.id })), "failed-precondition", "series-not-active");
    assert.equal((await snap(`series/${w.id}`)).status, "ended");
    assert.equal(await count(w.pen.uid, "series_cancelled"), 0);
  });

  it("a partial close returns internal; the end job's recovery pass finishes it", async () => {
    const w = await scene();
    const err = await errOf(cancelWith({ closeOptions: { ...staged, afterStage: crash } })(req(w.host, { seriesId: w.id })));
    assert.equal(err.code, "internal");
    assert.equal(err.message, "Couldn't do that. Try again.");
    assert.equal((await snap(`series/${w.id}`)).status, "cancelled");
    assert.equal((await snap(`requests/${rid(w.id, w.pen.uid)}`)).days.mon.status, "pending");
    const res = await createEndSeriesHandler({ db, now: () => new Date(), logger: silent, closeOptions: staged })();
    assert.equal(res.recovered, 1);
    assert.equal((await snap(`requests/${rid(w.id, w.pen.uid)}`)).days.mon.status, "declined");
    for (const u of [w.acc.uid, w.pen.uid]) assert.equal(await count(u, "series_cancelled"), 1);
  });

  it("logs carry no uid, email or name", async () => {
    const w = await scene();
    await cancel(req(w.host, { seriesId: w.id }));
    await errOf(cancelWith({ closeOptions: { ...staged, afterStage: crash } })(req(w.host, { seriesId: w.id }))).catch(() => {});
    const log = lines.join("\n");
    assert.match(log, /cancel-series complete/);
    for (const u of [w.host.uid, w.acc.uid, w.pen.uid]) assert.ok(!log.includes(u));
    assert.ok(!/@|Hosty|Pen\b/.test(log));
  });
});
