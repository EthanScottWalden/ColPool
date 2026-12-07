// Emulator tests for the daily end job (#47, ADR 0016). Fixed clocks; made-up data only.
import { beforeEach, describe, it } from "node:test";
import assert from "node:assert/strict";
import { createEndSeriesHandler } from "../../src/endSeries.ts";
import { requestId } from "../../src/shared/schema/request.ts";
import { addDays, pacificInstant } from "../../src/shared/time/index.ts";
import { validateSeriesInput } from "../../src/shared/validation/index.ts";
import { ctx, validInput } from "../validation/fixtures.ts";
import { db, decide, notifs, postedSeries, req, send, snap, student } from "../helpers/seats.ts";

const rid = requestId;
const lines: string[] = [];
const logger = { info: (m: string, d?: object) => lines.push(m + JSON.stringify(d ?? {})), error: (m: string, d?: object) => lines.push(m + JSON.stringify(d ?? {})) };
const job = (now: Date, closeOptions?: Parameters<typeof createEndSeriesHandler>[0] extends infer D ? (D extends { closeOptions?: infer C } ? C : never) : never) =>
  createEndSeriesHandler({ db, now: () => now, logger, closeOptions });
const count = async (uid: string, type: string) => (await notifs(uid)).filter((n) => n.type === type).length;

/** Host, one accepted rider (mon) and one pending-only rider (mon + wed). */
async function scene(endDate: string) {
  const host = await student("Hosty");
  const id = await postedSeries(host.uid, { weekdays: ["mon", "wed"], maxRiders: 4, endDate });
  const acc = await student("Acc");
  await send(req(acc, { seriesId: id, weekdays: ["mon"] }));
  await decide(req(host, { requestId: rid(id, acc.uid), weekday: "mon", decision: "accept" }));
  const pen = await student("Pen");
  await send(req(pen, { seriesId: id, weekdays: ["mon", "wed"] }));
  return { host, id, acc, pen };
}

beforeEach(async () => {
  lines.length = 0;
  await db.recursiveDelete(db.collection("series"));
});

for (const [label, today] of [["spring-forward night", "2027-03-14"], ["fall-back night", "2027-11-07"]] as const) {
  describe(`12:05 AM Pacific on the ${label} (${today})`, () => {
    const now = pacificInstant(today, "00:05");
    it("closes a series that ended yesterday, keeps one ending today", async () => {
      const gone = await scene(addDays(today, -1));
      const stays = await scene(today);
      const res = await job(now)();
      assert.equal(res.closed, 1);
      assert.equal((await snap(`series/${gone.id}`)).status, "ended");
      assert.equal((await snap(`series/${stays.id}`)).status, "active");
    });
  });
}

describe("endSeries with snapped dates (ADR 0019)", () => {
  it("ends a series entered Mon-Fri but saved Tue-Thu at 12:05 AM Pacific after its last riding day", async () => {
    const r = validateSeriesInput(
      { ...validInput(), startDate: "2027-03-08", endDate: "2027-03-12", weekdays: ["tue", "thu"], days: { tue: validInput().days.mon, thu: validInput().days.mon } },
      ctx({ now: new Date("2027-03-07T20:00:00Z") }),
    );
    assert.ok(r.ok);
    assert.equal(r.input.endDate, "2027-03-11"); // Thursday; the host entered Friday 03-12
    const host = await student("Snap");
    const id = await postedSeries(host.uid, { weekdays: ["tue", "thu"], endDate: r.input.endDate });
    // Thursday night 11:59 PM: still active. Friday 12:05 AM: ended (the entered end date would have waited a day).
    await job(pacificInstant("2027-03-11", "23:59"))();
    assert.equal((await snap(`series/${id}`)).status, "active");
    await job(pacificInstant("2027-03-12", "00:05"))();
    assert.equal((await snap(`series/${id}`)).status, "ended");
  });
});

describe("endSeries", () => {
  it("23:59 Pacific on the end date, after the UTC date rolled over: not closed", async () => {
    const w = await scene("2027-03-13");
    const now = pacificInstant("2027-03-13", "23:59");
    assert.equal(now.toISOString().slice(0, 10), "2027-03-14");
    await job(now)();
    assert.equal((await snap(`series/${w.id}`)).status, "active");
  });

  it("running twice sends exactly one series_ended each, pending-only riders included", async () => {
    const w = await scene("2027-03-13");
    const now = pacificInstant("2027-03-14", "00:05");
    await job(now)();
    const second = await job(now)();
    assert.deepEqual(second, { closed: 0, recovered: 0, failed: 0 });
    for (const u of [w.host.uid, w.acc.uid, w.pen.uid]) assert.equal(await count(u, "series_ended"), 1);
    const d = (await snap(`requests/${rid(w.id, w.pen.uid)}`)).days;
    assert.equal(d.mon.status, "declined");
    assert.equal(d.wed.declineReason, "series-ended");
    assert.ok((await snap(`series/${w.id}`)).endedAt);
  });

  // Recovery uses server time for endedAt / cancelledAt, so these tests run on the real clock.
  const crash = async () => { throw new Error("simulated crash"); };
  const staged = { maxTxWrites: 5, chunkWrites: 8 };

  it("finishes a partial end close on the next run", async () => {
    const w = await scene("2020-01-01");
    const now = new Date();
    const r1 = await job(now, { ...staged, afterStage: crash })().catch((e: Error) => e);
    assert.match(String((r1 as Error).message), /1 series failed/);
    assert.equal((await snap(`series/${w.id}`)).status, "ended");
    assert.equal((await snap(`requests/${rid(w.id, w.pen.uid)}`)).days.mon.status, "pending");
    const res = await job(now, staged)();
    assert.equal(res.recovered, 1);
    assert.equal((await snap(`requests/${rid(w.id, w.pen.uid)}`)).days.mon.status, "declined");
    for (const u of [w.host.uid, w.acc.uid, w.pen.uid]) assert.equal(await count(u, "series_ended"), 1);
    // Still inside the 2-day window: the series is re-checked (a read), nothing new is written.
    assert.deepEqual(await job(now, staged)(), { closed: 0, recovered: 1, failed: 0 });
    for (const u of [w.host.uid, w.acc.uid, w.pen.uid]) assert.equal(await count(u, "series_ended"), 1);
  });

  it("finishes a partial cancel close on the next run", async () => {
    const { closeSeries } = await import("../../src/shared/seats/index.ts");
    const w = await scene("2030-01-01");
    await assert.rejects(closeSeries(db, w.id, "cancel", new Date(), { ...staged, afterStage: crash }), /simulated crash/);
    assert.equal((await snap(`series/${w.id}`)).status, "cancelled");
    const res = await job(new Date(), staged)();
    assert.equal(res.recovered, 1);
    assert.equal((await snap(`requests/${rid(w.id, w.pen.uid)}`)).days.mon.status, "declined");
    assert.equal(await count(w.pen.uid, "series_cancelled"), 1);
    assert.equal(await count(w.host.uid, "series_cancelled"), 0);
  });

  it("one failing series does not stop the others, and the run throws at the end", async () => {
    const bad = await scene("2027-03-13");
    const good = await scene("2027-03-13");
    // A missing host profile makes the close of `bad` fail (SeatDataError); `good` is unaffected.
    await db.doc(`profiles/${bad.host.uid}`).delete();
    await assert.rejects(job(pacificInstant("2027-03-14", "00:05"))(), /1 series failed/);
    assert.equal((await snap(`series/${good.id}`)).status, "ended");
    assert.equal(await count(good.pen.uid, "series_ended"), 1);
    assert.match(lines.join("\n"), /end-series: close failed/);
  });

  it("logs carry no uid, email or address", async () => {
    const w = await scene("2027-03-13");
    await job(pacificInstant("2027-03-14", "00:05"))();
    const log = lines.join("\n");
    assert.match(log, /end-series complete/);
    for (const u of [w.host.uid, w.acc.uid, w.pen.uid]) assert.ok(!log.includes(u));
    assert.ok(!/@|Pickup|Hosty/.test(log));
  });
});
