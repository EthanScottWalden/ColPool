// Emulator tests for closeSeries (#44, ADR 0015). Made-up data only.
import { describe, it } from "node:test";
import assert from "node:assert/strict";
import { closeSeries } from "../../src/shared/seats/index.ts";
import { coReason, reqReason, scheduleEntryKey } from "../../src/shared/schema/keys.ts";
import { requestId } from "../../src/shared/schema/request.ts";
import type { Weekday } from "../../src/shared/schema/weekday.ts";
import { db, decide, notifs, NOW, postedSeries, req, send, snap, student, type Auth } from "../helpers/seats.ts";

type S = NonNullable<Auth>;
const rid = requestId;

/** Host with a series; `accepted` riders accepted on mon, `pending` riders pending on mon + wed. */
async function scene(accepted: number, pending: number) {
  const host = await student("Hosty");
  const id = await postedSeries(host.uid, { weekdays: ["mon", "wed"], maxRiders: 6 });
  await db.doc(`profileAccess/${host.uid}`).set({ activeHostedSeries: { [id]: true, OtherSeriesAAAAAAAAA: true } }, { merge: true });
  await db.doc(`schedules/${host.uid}`).set({
    entries: Object.fromEntries((["mon", "wed"] as Weekday[]).map((wd) => [scheduleEntryKey(id, wd), { seriesId: id, weekday: wd, role: "host", state: "hosting", startDate: "2026-11-16", endDate: "2026-12-18" }])),
  }, { merge: true });
  const acc: S[] = [];
  const pen: S[] = [];
  for (let i = 0; i < accepted; i++) {
    const r = await student(`Acc${i}`);
    await send(req(r, { seriesId: id, weekdays: ["mon"] }));
    await decide(req(host, { requestId: rid(id, r.uid), weekday: "mon", decision: "accept" }));
    acc.push(r);
  }
  for (let i = 0; i < pending; i++) {
    const r = await student(`Pen${i}`);
    await send(req(r, { seriesId: id, weekdays: ["mon", "wed"] }));
    pen.push(r);
  }
  return { host, id, acc, pen };
}
const viewer = async (owner: string, v: string, reason: string) => (await snap(`profileAccess/${owner}`))?.viewers?.[v]?.[reason];
const typeCount = async (uid: string, type: string) => (await notifs(uid)).filter((n) => n.type === type).length;

async function assertClosedState(w: Awaited<ReturnType<typeof scene>>, kind: "cancel" | "end") {
  const { host, id, acc, pen } = w;
  const s = await snap(`series/${id}`);
  assert.equal(s.status, kind === "cancel" ? "cancelled" : "ended");
  assert.ok(kind === "cancel" ? s.cancelledAt : s.endedAt);
  assert.deepEqual(s.openWeekdays, []);
  for (const r of pen) {
    const d = (await snap(`requests/${rid(id, r.uid)}`)).days;
    for (const wd of ["mon", "wed"]) {
      assert.equal(d[wd].status, "declined");
      assert.equal(d[wd].declineReason, kind === "cancel" ? "series-cancelled" : "series-ended");
      assert.ok(d[wd].declinedAt);
    }
    assert.equal((await snap(`schedules/${r.uid}`)).entries[scheduleEntryKey(id, "mon")], undefined);
  }
  for (const r of acc) {
    assert.equal((await snap(`requests/${rid(id, r.uid)}`)).days.mon.status, "accepted", "accepted days stay accepted");
    assert.equal((await snap(`schedules/${r.uid}`)).entries[scheduleEntryKey(id, "mon")], undefined);
  }
  for (const r of [...acc, ...pen]) {
    assert.equal(await viewer(r.uid, host.uid, reqReason(id)), undefined);
    assert.equal(await viewer(host.uid, r.uid, reqReason(id)), undefined);
    assert.equal(await typeCount(r.uid, kind === "cancel" ? "series_cancelled" : "series_ended"), 1, "each rider is told exactly once");
  }
  for (const a of acc) for (const b of acc) if (a !== b) assert.equal(await viewer(a.uid, b.uid, coReason(id, "mon")), undefined);
  assert.deepEqual((await snap(`profileAccess/${host.uid}`)).activeHostedSeries, { OtherSeriesAAAAAAAAA: true }, "only this series is dropped");
  assert.equal((await snap(`schedules/${host.uid}`)).entries[scheduleEntryKey(id, "mon")], undefined);
  assert.equal((await snap(`series/${id}/rosters/mon`)).riderIds.length, acc.length, "rosters are untouched");
  const hostNotes = await typeCount(host.uid, "series_ended") + (await typeCount(host.uid, "series_cancelled"));
  assert.equal(hostNotes, kind === "end" ? 1 : 0, "the host is told on end only");
}

describe("closeSeries", () => {
  it("one transaction: the full cancelled state", async () => {
    const w = await scene(2, 2);
    const res = await closeSeries(db, w.id, "cancel", NOW);
    assert.equal(res.stage, "single");
    assert.equal(res.chunks, 0);
    await assertClosedState(w, "cancel");
    const note = (await notifs(w.acc[0]!.uid)).find((n) => n.type === "series_cancelled");
    assert.equal(note.id, `series_cancelled_${w.id}`);
  });

  it("one transaction: end tells riders and the host once", async () => {
    const w = await scene(1, 1);
    await closeSeries(db, w.id, "end", NOW);
    await assertClosedState(w, "end");
    const host = (await notifs(w.host.uid)).find((n) => n.type === "series_ended");
    assert.equal(host.body, "Your series reached its end date on Dec 18.");
  });

  it("closing twice changes nothing the second time", async () => {
    const w = await scene(1, 1);
    await closeSeries(db, w.id, "cancel", NOW);
    const before = JSON.stringify(await notifs(w.acc[0]!.uid));
    const again = await closeSeries(db, w.id, "end", NOW);
    assert.equal(again.stage, "resumed");
    assert.equal(again.kind, "cancel", "a closed series keeps the kind it was closed with");
    assert.equal(JSON.stringify(await notifs(w.acc[0]!.uid)), before);
    assert.equal((await snap(`series/${w.id}`)).status, "cancelled");
    assert.equal(await closeSeries(db, "NoSuchSeriesAAAAAAAA", "cancel", NOW).then((r) => r.stage), "not-found");
  });

  it("staged: access ends in transaction 1, the rest follows in chunks", async () => {
    const w = await scene(2, 3);
    let afterOne: any;
    const lines: string[] = [];
    const logger = { info: (m: string, d?: object) => lines.push(m + JSON.stringify(d)), error: (m: string, d?: object) => lines.push(m + JSON.stringify(d)) };
    const res = await closeSeries(db, w.id, "end", NOW, {
      maxTxWrites: 5, chunkWrites: 8, logger,
      afterStage: async (stage) => {
        if (stage !== "atomic") return;
        const s = await snap(`series/${w.id}`);
        afterOne = {
          status: s.status,
          pending: (await snap(`requests/${rid(w.id, w.pen[0]!.uid)}`)).days.mon.status,
          reqAccess: await viewer(w.pen[0]!.uid, w.host.uid, reqReason(w.id)),
          coAccess: await viewer(w.acc[0]!.uid, w.acc[1]!.uid, coReason(w.id, "mon")),
          hosted: (await snap(`profileAccess/${w.host.uid}`)).activeHostedSeries,
          notes: await typeCount(w.pen[0]!.uid, "series_ended"),
        };
      },
    });
    assert.equal(res.stage, "staged");
    assert.ok(res.chunks >= 2, "several chunks");
    assert.deepEqual(afterOne, { status: "ended", pending: "pending", reqAccess: undefined, coAccess: undefined, hosted: { OtherSeriesAAAAAAAAA: true }, notes: 0 });
    await assertClosedState(w, "end");
    const log = lines.join("\n");
    assert.match(log, /close-series chunk/);
    for (const u of [w.host.uid, ...w.acc.map((a) => a.uid), ...w.pen.map((a) => a.uid)]) assert.ok(!log.includes(u), "no uid in logs");
    assert.ok(!/@|Pickup|Hosty/.test(log));
  });

  it("staged: a retry after a failure between chunks finishes without duplicates", async () => {
    const w = await scene(2, 4);
    const opts = { maxTxWrites: 5, chunkWrites: 8 };
    await assert.rejects(
      closeSeries(db, w.id, "cancel", NOW, { ...opts, afterStage: async (s) => { if (s === 0) throw new Error("simulated crash"); } }),
      /simulated crash/,
    );
    // Chunk 0 is done, the rest is not: some riders are told, some are not.
    const told = async () => Promise.all([...w.acc, ...w.pen].map((r) => typeCount(r.uid, "series_cancelled")));
    const partial = await told();
    assert.ok(partial.includes(1) && partial.includes(0), `partial state ${partial}`);
    const res = await closeSeries(db, w.id, "cancel", NOW, opts);
    assert.equal(res.stage, "resumed");
    await assertClosedState(w, "cancel");
    // A third call is a no-op.
    await closeSeries(db, w.id, "cancel", NOW, opts);
    assert.deepEqual(await told(), [1, 1, 1, 1, 1, 1]);
  });

  it("staged end: the host's notice exists once after a retry", async () => {
    const w = await scene(1, 3);
    const opts = { maxTxWrites: 4, chunkWrites: 5 };
    await assert.rejects(closeSeries(db, w.id, "end", NOW, { ...opts, afterStage: async (s) => { if (s === 0) throw new Error("boom"); } }), /boom/);
    await closeSeries(db, w.id, "end", NOW, opts);
    await assertClosedState(w, "end");
  });

  it("logs no address, email or uid on the single path either", async () => {
    const w = await scene(1, 1);
    const lines: string[] = [];
    const logger = { info: (m: string, d?: object) => lines.push(m + JSON.stringify(d)), error: (m: string, d?: object) => lines.push(m + JSON.stringify(d)) };
    await closeSeries(db, w.id, "cancel", NOW, { logger });
    const log = lines.join("\n");
    assert.ok(log.includes(w.id));
    assert.ok(!log.includes(w.host.uid) && !log.includes(w.acc[0]!.uid) && !/@|Pickup/.test(log));
  });
});
