import { describe, it } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import {
  COLLECTIONS,
  GENDER_OPTIONS,
  INTEREST_OPTIONS,
  MAJOR_OPTIONS,
  PROFILE_LIMITS,
  SERIES_LIMITS,
  SERIES_MUTABLE_FIELDS,
  REQUEST_DAY_STATUSES,
  DECLINE_REASONS,
  DAY_TRANSITIONS,
  canTransition,
  type RequestDayStatus,
  type RequestDayState,
  canonicalJson,
  hashSeriesInput,
  TRAIT_OPTIONS,
  WEEKDAYS,
  YEAR_OPTIONS,
  buildProfileOptionsDoc,
  coReason,
  reqReason,
  scheduleEntryKey,
} from "../../src/shared/schema/index.ts";

const KEBAB = /^[a-z0-9]+(-[a-z0-9]+)*$/;

describe("schema key builders", () => {
  it("are deterministic and match the documented shapes", () => {
    assert.equal(reqReason("s1"), "req:s1");
    assert.equal(reqReason("s1"), reqReason("s1"));
    assert.equal(coReason("s1", "tue"), "co:s1:tue");
    assert.equal(scheduleEntryKey("s1", "tue"), "s1_tue");
    assert.equal(scheduleEntryKey("s1", "tue"), scheduleEntryKey("s1", "tue"));
  });

  it("give distinct keys for distinct inputs", () => {
    const keys = new Set<string>();
    for (const d of WEEKDAYS) {
      keys.add(coReason("s1", d));
      keys.add(scheduleEntryKey("s1", d));
    }
    keys.add(reqReason("s1"));
    assert.equal(keys.size, WEEKDAYS.length * 2 + 1);
  });

  it("reject ids and weekdays that would break the key format", () => {
    assert.throws(() => reqReason(""));
    assert.throws(() => reqReason("a:b"));
    assert.throws(() => coReason("s1", "tuesday" as never));
    assert.throws(() => scheduleEntryKey("a/b", "mon"));
  });
});

describe("option lists", () => {
  const lists = {
    genders: GENDER_OPTIONS,
    years: YEAR_OPTIONS,
    majors: MAJOR_OPTIONS,
    interests: INTEREST_OPTIONS,
    traits: TRAIT_OPTIONS,
  };

  for (const [name, entries] of Object.entries(lists)) {
    it(`${name}: ids are unique, kebab-case ids (not labels), order is 1..n`, () => {
      const ids = entries.map((e) => e.id);
      assert.equal(new Set(ids).size, ids.length);
      for (const e of entries) {
        assert.match(e.id, KEBAB, `id "${e.id}" looks like a label`);
        assert.ok(e.label.length > 0);
      }
      assert.deepEqual(entries.map((e) => e.order), entries.map((_, i) => i + 1));
    });
  }

  it("years are ordered freshman to graduate (RC-21 closeness)", () => {
    assert.deepEqual(YEAR_OPTIONS.map((e) => e.id), ["freshman", "sophomore", "junior", "senior", "graduate"]);
  });

  it("majors hold the owner-supplied CBU list", () => {
    assert.equal(MAJOR_OPTIONS.length, 127);
  });

  it("the seed doc's parallel id arrays equal the entry ids", () => {
    const doc = buildProfileOptionsDoc();
    assert.deepEqual(doc.genderIds, doc.genders.map((e) => e.id));
    assert.deepEqual(doc.yearIds, doc.years.map((e) => e.id));
    assert.deepEqual(doc.majorIds, doc.majors.map((e) => e.id));
    assert.deepEqual(doc.interestIds, doc.interests.map((e) => e.id));
    assert.deepEqual(doc.traitIds, doc.traits.map((e) => e.id));
  });
});

describe("collections and docs", () => {
  it("collection names are unique", () => {
    const names = Object.values(COLLECTIONS);
    assert.equal(new Set(names).size, names.length);
  });

  it("RC-30 and series constants match docs/data-model.md", () => {
    const md = readFileSync(join(import.meta.dirname, "../../../docs/data-model.md"), "utf8");
    const documented = new Map<string, number>();
    for (const m of md.matchAll(/^\|\s*`([A-Za-z]+)`\s*\|\s*(\d+)\s*\|/gm)) {
      documented.set(m[1] as string, Number(m[2]));
    }
    assert.deepEqual(Object.fromEntries(documented), { ...PROFILE_LIMITS, ...SERIES_LIMITS });
  });
});

describe("series contract (#20)", () => {
  it("series and seriesDrafts are collections", () => {
    assert.equal(COLLECTIONS.series, "series");
    assert.equal(COLLECTIONS.seriesDrafts, "seriesDrafts");
  });

  it("only seats and status are mutable after posting", () => {
    assert.deepEqual([...SERIES_MUTABLE_FIELDS], ["openSeats", "openWeekdays", "status", "cancelledAt", "endedAt"]);
  });

  it("the canonical hash is stable under key reordering", () => {
    const a = { b: 1, a: { y: [1, { q: 1, p: 2 }], x: "s" }, c: null };
    const b = { c: null, a: { x: "s", y: [1, { p: 2, q: 1 }] }, b: 1 };
    assert.equal(canonicalJson(a), canonicalJson(b));
    assert.equal(hashSeriesInput(a), hashSeriesInput(b));
    assert.match(hashSeriesInput(a), /^[0-9a-f]{64}$/);
  });

  it("the hash changes when a value, array order or key changes", () => {
    const base = hashSeriesInput({ a: [1, 2], b: "x" });
    assert.notEqual(base, hashSeriesInput({ a: [2, 1], b: "x" }));
    assert.notEqual(base, hashSeriesInput({ a: [1, 2], b: "y" }));
    assert.notEqual(base, hashSeriesInput({ a: [1, 2], c: "x" }));
  });

  it("undefined properties are ignored; non-finite numbers are rejected", () => {
    assert.equal(hashSeriesInput({ a: 1, b: undefined }), hashSeriesInput({ a: 1 }));
    assert.throws(() => hashSeriesInput({ a: Number.NaN }));
  });

  it("non-plain objects are rejected instead of hashing as {}", () => {
    assert.throws(() => hashSeriesInput({ a: new Date(0) }));
    assert.throws(() => hashSeriesInput({ a: new Map() }));
  });
});

describe("request lifecycle contract (#26)", () => {
  it("has the exact status and decline reason values", () => {
    assert.deepEqual([...REQUEST_DAY_STATUSES], ["pending", "accepted", "declined", "withdrawn", "left", "removed"]);
    assert.deepEqual([...DECLINE_REASONS], ["host", "full", "conflict", "series-cancelled", "series-ended"]);
  });

  it("allows exactly the documented transitions and no others", () => {
    const allowed = new Set(["pending>accepted", "pending>declined", "pending>withdrawn", "accepted>left", "accepted>removed"]);
    for (const from of REQUEST_DAY_STATUSES) {
      for (const to of REQUEST_DAY_STATUSES) {
        assert.equal(canTransition(from, to), allowed.has(`${from}>${to}`), `${from} -> ${to}`);
      }
    }
  });

  it("terminal statuses have no exits", () => {
    for (const s of ["declined", "withdrawn", "left", "removed"] as RequestDayStatus[]) {
      assert.deepEqual(DAY_TRANSITIONS[s], []);
    }
  });

  it("the pending shape written by sendRequest still type-checks", () => {
    const day: RequestDayState = { status: "pending" };
    assert.deepEqual(day, { status: "pending" });
  });
});
