// Developer-run script (#50, ADR 0020): turns the app's Logcat lines (and, for notifications, perf-notify.ts's CSV)
// into the numbers and Markdown block for the ADR. Reads files only; no network, no Firebase.
// Usage: node scripts/perf-report.ts --logcat <file> [--csv <file> --skew-ms <n>]
//   --skew-ms  how far the device clock is ahead of this machine's clock (device minus host), in ms. Default 0.
// Logcat lines come from:  adb logcat -d -s ColPoolPerf:I > perf-logcat.txt
import { readFileSync } from "node:fs";
import { ScriptError } from "./seed-dev-accounts.ts";

export const SEARCH_LIMIT_MS = 3000;
export const NOTIFICATION_LIMIT_MS = 10_000;
export const PASS_SHARE = 0.95;

export interface SearchRun {
  run: number;
  ms: number;
  results: number;
}
export interface BannerShown {
  id: string;
  shownAtMs: number;
  /** Server createdAt in epoch ms, or null when the app logged -1 (not yet resolved). */
  createdAtMs: number | null;
}
export interface Parsed {
  searches: SearchRun[];
  banners: BannerShown[];
}

/** Reads the ColPoolPerf lines out of a Logcat dump. Other lines are ignored; the first banner line per id wins. */
export function parseLogcat(text: string): Parsed {
  const searches: SearchRun[] = [];
  const banners = new Map<string, BannerShown>();
  for (const line of text.split(/\r?\n/)) {
    if (!line.includes("ColPoolPerf")) continue;
    const s = /search first-frame run=(\d+) ms=(\d+) results=(\d+)/.exec(line);
    if (s) {
      searches.push({ run: Number(s[1]), ms: Number(s[2]), results: Number(s[3]) });
      continue;
    }
    const b = /notification banner-shown id=(\S+) shownAtMs=(\d+) createdAtMs=(-?\d+)/.exec(line);
    if (b && !banners.has(b[1] as string)) {
      banners.set(b[1] as string, { id: b[1] as string, shownAtMs: Number(b[2]), createdAtMs: Number(b[3]) < 0 ? null : Number(b[3]) });
    }
  }
  return { searches, banners: [...banners.values()] };
}

/** Decodes a file Windows may have written as UTF-16. */
export function decodeLogcat(buf: Buffer): string {
  if (buf.length >= 2 && buf[0] === 0xff && buf[1] === 0xfe) return buf.subarray(2).toString("utf16le");
  return buf.toString("utf8").replace(/^﻿/, "");
}

export function parseCsv(text: string): { id: string; t0Ms: number }[] {
  const rows = text.split(/\r?\n/).map((l) => l.trim()).filter(Boolean);
  if (rows[0] !== "id,t0_ms") throw new ScriptError("The CSV must start with the header id,t0_ms (written by perf-notify.ts).");
  return rows.slice(1).map((r) => {
    const [id, t0] = r.split(",");
    if (!id || t0 === undefined || !Number.isFinite(Number(t0))) throw new ScriptError(`Bad CSV row: ${r}`);
    return { id, t0Ms: Number(t0) };
  });
}

export interface Stats {
  /** Events counted: every one expected, including those with no measurement. */
  n: number;
  /** Events with no measurement (no banner line); they count as over the limit. */
  missing: number;
  p50: number | null;
  p95: number | null;
  max: number | null;
  underLimit: number;
  share: number;
  limitMs: number;
  pass: boolean;
}

/** Nearest-rank percentile of a sorted list; null when that rank falls on a missing event. */
function rank(sorted: readonly number[], n: number, p: number): number | null {
  const i = Math.ceil(p * n) - 1;
  return i < sorted.length ? (sorted[i] as number) : null;
}

export function stats(values: readonly number[], expected: number, limitMs: number): Stats {
  const sorted = [...values].sort((a, b) => a - b);
  const n = Math.max(expected, values.length);
  const underLimit = sorted.filter((v) => v < limitMs).length;
  const share = n === 0 ? 0 : underLimit / n;
  return {
    n,
    missing: n - values.length,
    p50: rank(sorted, n, 0.5),
    p95: rank(sorted, n, 0.95),
    max: n > values.length ? null : (sorted[sorted.length - 1] ?? null),
    underLimit,
    share,
    limitMs,
    pass: n > 0 && share >= PASS_SHARE,
  };
}

export interface Joined {
  /** Host-clock ms from t0 to the banner, for events that have a banner line. */
  eventToBanner: number[];
  /** Server createdAt to banner, same events with a createdAt. */
  createdToBanner: number[];
  /** t0 to createdAt (the function and the write). */
  eventToCreated: number[];
  expected: number;
}

export function joinNotifications(events: readonly { id: string; t0Ms: number }[], banners: readonly BannerShown[], skewMs: number): Joined {
  const byId = new Map(banners.map((b) => [b.id, b]));
  const j: Joined = { eventToBanner: [], createdToBanner: [], eventToCreated: [], expected: events.length };
  for (const e of events) {
    const b = byId.get(e.id);
    if (!b) continue;
    const shown = b.shownAtMs - skewMs;
    j.eventToBanner.push(shown - e.t0Ms);
    if (b.createdAtMs !== null) {
      j.createdToBanner.push(shown - b.createdAtMs);
      j.eventToCreated.push(b.createdAtMs - e.t0Ms);
    }
  }
  return j;
}

const sec = (ms: number | null) => (ms === null ? "n/a (missing)" : `${(ms / 1000).toFixed(2)} s`);
const pct = (x: number) => `${(x * 100).toFixed(1)}%`;

function statsRows(label: string, s: Stats, limitLabel: string): string[] {
  return [
    `| ${label} | ${s.n} | ${sec(s.p50)} | ${sec(s.p95)} | ${sec(s.max)} | ${pct(s.share)} under ${limitLabel} (${s.underLimit} of ${s.n}) | ${s.pass ? "meets 95%" : "below 95%"} |`,
  ];
}

export interface Report {
  lines: string[];
  search: Stats | null;
  notify: Stats | null;
}

export function buildReport(parsed: Parsed, csv: { id: string; t0Ms: number }[] | null, skewMs: number, expectedSearches?: number): Report {
  const lines: string[] = [];
  let search: Stats | null = null;
  let notify: Stats | null = null;
  const table: string[] = ["| Measure | n | p50 | p95 | max | Share | Verdict |", "|---|---|---|---|---|---|---|"];

  if (parsed.searches.length > 0 || expectedSearches) {
    search = stats(parsed.searches.map((r) => r.ms), expectedSearches ?? parsed.searches.length, SEARCH_LIMIT_MS);
    lines.push(`Search: ${parsed.searches.length} runs logged (chip tap to first frame of the results).`);
    table.push(...statsRows("Search (chip tap to first frame)", search, "3 s"));
  }
  if (csv) {
    const j = joinNotifications(csv, parsed.banners, skewMs);
    notify = stats(j.eventToBanner, j.expected, NOTIFICATION_LIMIT_MS);
    lines.push(`Notifications: ${csv.length} events, ${j.eventToBanner.length} matched to a banner line, ${notify.missing} missing. Clock skew applied: ${skewMs} ms (device minus host).`);
    table.push(...statsRows("Notification (event to banner)", notify, "10 s"));
    if (j.createdToBanner.length > 0) {
      const c = stats(j.createdToBanner, j.createdToBanner.length, NOTIFICATION_LIMIT_MS);
      const w = stats(j.eventToCreated, j.eventToCreated.length, NOTIFICATION_LIMIT_MS);
      table.push(...statsRows("  of which createdAt to banner", c, "10 s"));
      table.push(...statsRows("  of which event to createdAt", w, "10 s"));
    }
  }
  if (!search && !notify) throw new ScriptError("No ColPoolPerf search lines and no CSV: nothing to report.");
  lines.push("", ...table);
  return { lines, search, notify };
}

export function main(argv: readonly string[], out: (l: string) => void, err: (l: string) => void): number {
  try {
    let logcat: string | undefined;
    let csv: string | undefined;
    let skew = 0;
    for (let i = 0; i < argv.length; i++) {
      const v = argv[i + 1];
      if (argv[i] === "--logcat" && v) logcat = argv[++i];
      else if (argv[i] === "--csv" && v) csv = argv[++i];
      else if (argv[i] === "--skew-ms" && v) skew = Number(argv[++i]);
      else throw new ScriptError(`Unknown or incomplete argument: ${argv[i]}`);
    }
    if (!logcat) throw new ScriptError("Usage: perf-report.ts --logcat <file> [--csv <file> --skew-ms <n>]");
    if (!Number.isFinite(skew)) throw new ScriptError("--skew-ms must be a number.");
    const parsed = parseLogcat(decodeLogcat(readFileSync(logcat)));
    const rows = csv ? parseCsv(readFileSync(csv, "utf8")) : null;
    const report = buildReport(parsed, rows, skew);
    for (const l of report.lines) out(l);
    return 0;
  } catch (e) {
    err(`Error: ${(e as Error).message}`);
    return 1;
  }
}

if (import.meta.main) {
  process.exit(main(process.argv.slice(2), (l) => console.log(l), (l) => console.error(l)));
}
