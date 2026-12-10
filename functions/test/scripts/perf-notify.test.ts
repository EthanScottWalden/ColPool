import { describe, it } from "node:test";
import assert from "node:assert/strict";
import { CSV_HEADER, csvLine, main, parseArgs } from "../../scripts/perf-notify.ts";

describe("perf-notify", () => {
  it("defaults to 60 events 12 seconds apart, from the first spare rider of the full dataset", () => {
    assert.deepEqual(parseArgs([]), { count: 60, interval: 12, out: "perf-notify.csv", first: 900 });
  });

  it("takes --count, --interval, --out and --first", () => {
    assert.deepEqual(parseArgs(["--count", "5", "--interval", "0", "--out", "x.csv", "--first", "10"]), { count: 5, interval: 0, out: "x.csv", first: 10 });
  });

  it("rejects bad arguments", () => {
    assert.throws(() => parseArgs(["--count", "0"]), /--count/);
    assert.throws(() => parseArgs(["--interval", "-1"]), /--interval/);
    assert.throws(() => parseArgs(["--count"]), /Missing value/);
    assert.throws(() => parseArgs(["--nope", "1"]), /Unknown argument/);
  });

  it("writes the id and t0 columns perf-report reads", () => {
    assert.equal(CSV_HEADER, "id,t0_ms");
    assert.equal(csvLine("request_new_s_r", 1765000000000), "request_new_s_r,1765000000000");
  });

  it("refuses to run outside the emulators", async () => {
    const errs: string[] = [];
    assert.equal(await main([], {}, () => {}, (l) => errs.push(l)), 1);
    assert.match(errs[0] ?? "", /emulators only/);
    assert.equal(await main([], { FIREBASE_AUTH_EMULATOR_HOST: "10.0.0.5:9099", FIRESTORE_EMULATOR_HOST: "127.0.0.1:8080" }, () => {}, (l) => errs.push(l)), 1);
    assert.match(errs[1] ?? "", /on this machine/);
  });
});
