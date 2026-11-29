import { describe, it, beforeEach } from "node:test";
import assert from "node:assert/strict";
import { getFirestore } from "firebase-admin/firestore";
import { adminApp } from "../../src/admin.ts";
import {
  addRosterRider,
  readRoster,
  removeRosterRider,
  rosterRef,
  RosterFullError,
} from "../../src/shared/roster/index.ts";
import { COLLECTIONS, ROSTERS_SUBCOLLECTION } from "../../src/shared/schema/collections.ts";
import { SERIES_LIMITS } from "../../src/shared/schema/limits.ts";

const db = getFirestore(adminApp());
const SERIES = "RosterSeries0123456789";
const HOST = "host-uid-1";
const rider = (n: number) => `rider-uid-${n}`;

const add = (wd: "mon" | "tue", riderId: string) =>
  db.runTransaction(async (tx) => {
    const cur = await readRoster(tx, db, SERIES, wd);
    addRosterRider(tx, db, SERIES, wd, HOST, riderId, cur);
  });
const remove = (wd: "mon" | "tue", riderId: string) =>
  db.runTransaction(async (tx) => {
    const cur = await readRoster(tx, db, SERIES, wd);
    removeRosterRider(tx, db, SERIES, wd, riderId, cur);
  });
const read = async (wd: "mon" | "tue") => (await rosterRef(db, SERIES, wd).get()).data();

describe("roster writer (#166)", () => {
  beforeEach(async () => {
    await db.recursiveDelete(db.collection(COLLECTIONS.series).doc(SERIES).collection(ROSTERS_SUBCOLLECTION));
  });

  it("uses the layout series/{id}/rosters/{weekday}", () => {
    assert.equal(rosterRef(db, SERIES, "mon").path, `series/${SERIES}/rosters/mon`);
  });

  it("lazily creates the doc with hostId and the first rider", async () => {
    assert.equal(await read("mon"), undefined);
    await add("mon", rider(1));
    assert.deepEqual(await read("mon"), { hostId: HOST, riderIds: [rider(1)] });
    assert.equal(await read("tue"), undefined);
  });

  it("adds more riders and keeps one doc per weekday", async () => {
    await add("mon", rider(1));
    await add("mon", rider(2));
    await add("tue", rider(3));
    assert.deepEqual(await read("mon"), { hostId: HOST, riderIds: [rider(1), rider(2)] });
    assert.deepEqual(await read("tue"), { hostId: HOST, riderIds: [rider(3)] });
  });

  it("re-adding the same rider is idempotent", async () => {
    await add("mon", rider(1));
    await add("mon", rider(1));
    assert.deepEqual(await read("mon"), { hostId: HOST, riderIds: [rider(1)] });
  });

  it("removes a rider, keeps the doc, and ignores unknown riders or missing docs", async () => {
    await add("mon", rider(1));
    await add("mon", rider(2));
    await remove("mon", rider(1));
    assert.deepEqual(await read("mon"), { hostId: HOST, riderIds: [rider(2)] });
    await remove("mon", rider(9));
    await remove("tue", rider(1));
    assert.equal(await read("tue"), undefined);
    await remove("mon", rider(2));
    assert.deepEqual(await read("mon"), { hostId: HOST, riderIds: [] });
  });

  it("refuses to exceed the maximum and leaves the roster unchanged", async () => {
    for (let i = 1; i <= SERIES_LIMITS.ridersMax; i++) await add("mon", rider(i));
    await assert.rejects(add("mon", rider(99)), RosterFullError);
    const data = await read("mon");
    assert.equal(data?.["riderIds"].length, SERIES_LIMITS.ridersMax);
    await add("mon", rider(1)); // already listed: still fine when full
    await remove("mon", rider(1));
    await add("mon", rider(99));
    assert.equal((await read("mon"))?.["riderIds"].length, SERIES_LIMITS.ridersMax);
  });

  it("rejects bad ids and weekdays before writing", () => {
    assert.throws(() => rosterRef(db, "bad/id", "mon"));
    assert.throws(() => rosterRef(db, SERIES, "xyz" as never));
  });
});
