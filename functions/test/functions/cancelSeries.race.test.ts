// Race tests: cancelSeries against decideRequestDay (accept) and sendRequest (#49, RISK-03).
// Each case runs 20 times with fresh ids and checks the outcome and the consistency afterwards.
import { describe, it } from "node:test";
import assert from "node:assert/strict";
import { createCancelSeriesHandler } from "../../src/cancelSeries.ts";
import { requestId } from "../../src/shared/schema/request.ts";
import { assertSeatInvariants, db, decide, NOW, notifs, postedSeries, req, send, silent, snap, student } from "../helpers/seats.ts";

const RUNS = 20;
const rid = requestId;
const cancel = createCancelSeriesHandler({ db, now: () => NOW, logger: silent });
const typeCount = async (uid: string, type: string) => (await notifs(uid)).filter((n) => n.type === type).length;
const reason = (r: PromiseSettledResult<unknown>) =>
  r.status === "rejected" ? `${(r.reason as any).code}:${(r.reason as any).details?.reason ?? ""}` : "ok";

describe("cancelSeries races", () => {
  it("an accept racing a cancel: either order leaves seats, roster, request and notifications consistent", async () => {
    let acceptWon = 0;
    let cancelWon = 0;
    for (let i = 0; i < RUNS; i++) {
      const host = await student();
      const rider = await student();
      const id = await postedSeries(host.uid, { maxRiders: 2, weekdays: ["mon"] });
      await send(req(rider, { seriesId: id, weekdays: ["mon"] }));
      const [acc, can] = await Promise.allSettled([
        decide(req(host, { requestId: rid(id, rider.uid), weekday: "mon", decision: "accept" })),
        cancel(req(host, { seriesId: id })),
      ]);
      assert.equal(can.status, "fulfilled", `run ${i}: cancel ${reason(can)}`);
      const s = await snap(`series/${id}`);
      assert.equal(s.status, "cancelled");
      const day = (await snap(`requests/${rid(id, rider.uid)}`)).days.mon.status;
      const roster = (await snap(`series/${id}/rosters/mon`))?.riderIds ?? [];
      const cancelledNotes = await typeCount(rider.uid, "series_cancelled");
      if (acc.status === "fulfilled") {
        // Accept first: the accepted day stays accepted (owner decision 2026-11-29) and the rider is told once.
        acceptWon++;
        assert.equal(day, "accepted", `run ${i}`);
        assert.deepEqual(roster, [rider.uid]);
        assert.equal(await typeCount(rider.uid, "day_accepted"), 1);
      } else {
        // Cancel first: the accept is refused and the pending day is declined by the cleanup.
        cancelWon++;
        assert.equal(reason(acc), "failed-precondition:series-not-active", `run ${i}`);
        assert.equal(day, "declined", `run ${i}`);
        assert.deepEqual(roster, []);
        assert.equal(await typeCount(rider.uid, "day_accepted"), 0);
      }
      assert.equal(cancelledNotes, 1, `run ${i}: one series_cancelled`);
      assert.equal(await typeCount(host.uid, "series_cancelled"), 0);
      await assertSeatInvariants(id, { closed: true });
    }
    console.log(`  accept-vs-cancel: accept first ${acceptWon}, cancel first ${cancelWon}`);
  });

  it("a request racing a cancel: refused, or cleaned up; never left pending on a cancelled series", async () => {
    let sentFirst = 0;
    let refused = 0;
    for (let i = 0; i < RUNS; i++) {
      const host = await student();
      const rider = await student();
      const id = await postedSeries(host.uid, { maxRiders: 2, weekdays: ["mon"] });
      const [snd, can] = await Promise.allSettled([
        send(req(rider, { seriesId: id, weekdays: ["mon"] })),
        cancel(req(host, { seriesId: id })),
      ]);
      assert.equal(can.status, "fulfilled", `run ${i}: cancel ${reason(can)}`);
      assert.equal((await snap(`series/${id}`)).status, "cancelled");
      const request = await snap(`requests/${rid(id, rider.uid)}`);
      if (snd.status === "fulfilled") {
        sentFirst++;
        assert.equal(request.days.mon.status, "declined", `run ${i}: pending left on a cancelled series`);
        assert.equal(await typeCount(rider.uid, "series_cancelled"), 1, `run ${i}`);
      } else {
        refused++;
        assert.equal(reason(snd), "failed-precondition:series-not-active", `run ${i}`);
        assert.equal(request, undefined);
        assert.equal(await typeCount(rider.uid, "series_cancelled"), 0);
        assert.equal((await snap(`schedules/${rider.uid}`)), undefined);
      }
      await assertSeatInvariants(id, { closed: true });
    }
    console.log(`  request-vs-cancel: request first ${sentFirst}, refused ${refused}`);
  });
});
