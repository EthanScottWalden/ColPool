import { describe, it } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { buildReport, decodeLogcat, joinNotifications, main, parseCsv, parseLogcat, stats } from "../../scripts/perf-report.ts";

const dir = join(dirname(fileURLToPath(import.meta.url)), "../fixtures/perf");
const logcat = readFileSync(join(dir, "logcat-sample.txt"), "utf8");
const csv = readFileSync(join(dir, "notify-sample.csv"), "utf8");

describe("perf-report", () => {
  it("reads only ColPoolPerf search and banner lines, first banner line per id", () => {
    const p = parseLogcat(logcat);
    assert.deepEqual(p.searches.map((s) => [s.run, s.ms, s.results]), [[1, 410, 7], [2, 950, 12], [3, 3200, 30], [4, 2999, 30]]);
    assert.deepEqual(p.banners.map((b) => b.id), ["request_new_ser1_ridA", "request_new_ser1_ridB", "request_new_ser1_ridC"]);
    assert.equal(p.banners[0]?.shownAtMs, 1765000004000);
    assert.equal(p.banners[2]?.createdAtMs, null);
  });

  it("percentiles use the nearest rank and the share counts strictly under the limit", () => {
    const s = stats([410, 950, 3200, 2999], 4, 3000);
    assert.equal(s.p50, 950);
    assert.equal(s.p95, 3200);
    assert.equal(s.max, 3200);
    assert.equal(s.underLimit, 3);
    assert.equal(s.share, 0.75);
    assert.equal(s.pass, false);
    const twenty = stats(Array.from({ length: 20 }, (_, i) => (i + 1) * 100), 20, 3000);
    assert.equal(twenty.p95, 1900);
    assert.equal(twenty.pass, true);
  });

  it("joins events to banners and subtracts the clock skew", () => {
    const j = joinNotifications(parseCsv(csv), parseLogcat(logcat).banners, 1000);
    // A: 4000 - 1000 = 3000 after t0. B: 26000 - 1000 - 12000 = 13000. C: 48500 - 1000 - 24000 = 23500. D has no banner.
    assert.deepEqual(j.eventToBanner, [3000, 13000, 23500]);
    assert.equal(j.expected, 4);
    // createdAt is server (host) time: A shown at 3000 host-ms vs createdAt 1500; B 25000 vs 13000.
    assert.deepEqual(j.createdToBanner, [1500, 12000]);
    assert.deepEqual(j.eventToCreated, [1500, 1000]);
  });

  it("an event with no banner counts as over the limit and blocks p95 and max", () => {
    const j = joinNotifications(parseCsv(csv), parseLogcat(logcat).banners, 1000);
    const s = stats(j.eventToBanner, j.expected, 10_000);
    assert.equal(s.n, 4);
    assert.equal(s.missing, 1);
    assert.equal(s.underLimit, 1);
    assert.equal(s.share, 0.25);
    assert.equal(s.max, null);
    assert.equal(s.p95, null);
    assert.equal(s.p50, 13000);
  });

  it("prints the numbers and a Markdown table", () => {
    const lines: string[] = [];
    const code = main(["--logcat", join(dir, "logcat-sample.txt"), "--csv", join(dir, "notify-sample.csv"), "--skew-ms", "1000"], (l) => lines.push(l), (l) => assert.fail(l));
    assert.equal(code, 0);
    const text = lines.join("\n");
    assert.match(text, /\| Measure \| n \| p50 \| p95 \| max \| Share \| Verdict \|/);
    assert.match(text, /\| Search \(chip tap to first frame\) \| 4 \| 0\.95 s \| 3\.20 s \| 3\.20 s \| 75\.0% under 3 s \(3 of 4\) \| below 95% \|/);
    assert.match(text, /\| Notification \(event to banner\) \| 4 \| 13\.00 s \| n\/a \(missing\) \| n\/a \(missing\) \| 25\.0% under 10 s \(1 of 4\) \| below 95% \|/);
    assert.match(text, /Clock skew applied: 1000 ms/);
  });

  it("reports an error for a bad CSV or no data", () => {
    assert.throws(() => parseCsv("a,b\n1,2"), /header id,t0_ms/);
    assert.throws(() => buildReport({ searches: [], banners: [] }, null, 0), /nothing to report/);
    const errs: string[] = [];
    assert.equal(main([], () => {}, (l) => errs.push(l)), 1);
    assert.match(errs[0] ?? "", /Usage/);
  });

  it("decodes a UTF-16 file written by a Windows shell", () => {
    const line = "I ColPoolPerf: search first-frame run=1 ms=5 results=0 days=1";
    const buf = Buffer.concat([Buffer.from([0xff, 0xfe]), Buffer.from(line, "utf16le")]);
    assert.equal(parseLogcat(decodeLogcat(buf)).searches[0]?.ms, 5);
  });
});
