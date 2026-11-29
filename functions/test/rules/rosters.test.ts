import { after, before, beforeEach, describe, it } from "node:test";
import { assertFails, assertSucceeds } from "@firebase/rules-unit-testing";
import type { RulesTestEnvironment } from "@firebase/rules-unit-testing";
import { collection, collectionGroup, deleteDoc, doc, getDoc, getDocs, setDoc, setLogLevel, updateDoc } from "firebase/firestore";
import { createRulesEnv } from "../helpers/rulesEnv.ts";
import {
  authedStudent,
  coRiderStudent,
  hostStudent,
  institutionUser,
  requesterStudent,
  rulesContext,
  studentWithoutConsent,
  unauthenticated,
  unrelatedStudent,
  type Persona,
} from "../helpers/personas.ts";
import { seedBase } from "../helpers/rulesSeed.ts";

setLogLevel("silent");

const HOST = hostStudent();
const RIDER = coRiderStudent(); // accepted on mon only
const OTHER_RIDER = authedStudent(); // accepted on fri only
const REQUESTER = requesterStudent(); // requested, not accepted
const uid = (p: Persona) => p.uid as string;

describe("weekday roster rules (#166)", () => {
  let env: RulesTestEnvironment;
  before(async () => {
    env = await createRulesEnv();
  });
  after(async () => {
    await env.cleanup();
  });

  const setStatus = (status: string) =>
    env.withSecurityRulesDisabled(async (ctx) => {
      await setDoc(doc(ctx.firestore(), "series", "s1"), { hostId: uid(HOST), status });
    });

  beforeEach(async () => {
    await env.clearFirestore();
    await seedBase(env, [institutionUser()]);
    await setStatus("active");
    await env.withSecurityRulesDisabled(async (ctx) => {
      const db = ctx.firestore();
      await setDoc(doc(db, "series", "s1", "rosters", "mon"), { hostId: uid(HOST), riderIds: [uid(RIDER)] });
      await setDoc(doc(db, "series", "s1", "rosters", "fri"), { hostId: uid(HOST), riderIds: [uid(OTHER_RIDER)] });
    });
  });

  const dbOf = (p: Persona) => rulesContext(env, p).firestore();
  const roster = (p: Persona, wd: string) => doc(dbOf(p), "series", "s1", "rosters", wd);

  it("the host can get any weekday roster", async () => {
    await assertSucceeds(getDoc(roster(HOST, "mon")));
    await assertSucceeds(getDoc(roster(HOST, "fri")));
  });

  it("an accepted rider can get only their weekday", async () => {
    await assertSucceeds(getDoc(roster(RIDER, "mon")));
    await assertFails(getDoc(roster(RIDER, "fri")));
    await assertSucceeds(getDoc(roster(OTHER_RIDER, "fri")));
    await assertFails(getDoc(roster(OTHER_RIDER, "mon")));
  });

  it("a requester who is not accepted is denied", async () => {
    await assertFails(getDoc(roster(REQUESTER, "mon")));
    await assertFails(getDoc(roster(unrelatedStudent(), "mon")));
  });

  for (const p of [institutionUser(), studentWithoutConsent(), unauthenticated()]) {
    it(`${p.name} is denied`, async () => {
      await assertFails(getDoc(roster(p, "mon")));
    });
  }

  it("an institution account or unconsented user listed on the roster is still denied", async () => {
    await env.withSecurityRulesDisabled(async (ctx) => {
      await setDoc(doc(ctx.firestore(), "series", "s1", "rosters", "wed"), {
        hostId: uid(HOST),
        riderIds: [uid(institutionUser()), uid(studentWithoutConsent())],
      });
    });
    await assertFails(getDoc(roster(institutionUser(), "wed")));
    await assertFails(getDoc(roster(studentWithoutConsent(), "wed")));
  });

  for (const status of ["cancelled", "ended"]) {
    it(`denied for host and rider after the series is ${status}`, async () => {
      await setStatus(status);
      await assertFails(getDoc(roster(HOST, "mon")));
      await assertFails(getDoc(roster(RIDER, "mon")));
    });
  }

  it("a missing roster doc is denied", async () => {
    await assertFails(getDoc(roster(HOST, "tue")));
  });

  it("list and collection-group queries are denied", async () => {
    for (const p of [HOST, RIDER]) {
      await assertFails(getDocs(collection(dbOf(p), "series", "s1", "rosters")));
      await assertFails(getDocs(collectionGroup(dbOf(p), "rosters")));
    }
  });

  describe("client writes are denied, host and riders included", () => {
    for (const p of [HOST, RIDER, unrelatedStudent()]) {
      it(`${p.name} cannot create, update or delete`, async () => {
        await assertFails(setDoc(roster(p, "tue"), { hostId: uid(HOST), riderIds: [uid(p)] }));
        await assertFails(setDoc(roster(p, "tue"), { hostId: uid(HOST), riderIds: [uid(p)] }, { merge: true }));
        await assertFails(setDoc(roster(p, "mon"), { hostId: uid(HOST), riderIds: [uid(RIDER), uid(p)] }));
        await assertFails(updateDoc(roster(p, "mon"), { riderIds: [] }));
        await assertFails(deleteDoc(roster(p, "mon")));
      });
    }
    it("the roster is unchanged afterwards", async () => {
      await env.withSecurityRulesDisabled(async (ctx) => {
        const snap = await getDoc(doc(ctx.firestore(), "series", "s1", "rosters", "mon"));
        if (JSON.stringify(snap.get("riderIds")) !== JSON.stringify([uid(RIDER)])) throw new Error("changed");
      });
    });
  });
});
