import { describe, it } from "node:test";
import assert from "node:assert/strict";
import { readdirSync, readFileSync, statSync } from "node:fs";
import { dirname, join, relative, resolve } from "node:path";
import { fileURLToPath } from "node:url";

// #51 / RC-28 / ARCHITECTURE section 2: the Routes API is reached by the route-preview function only, and the backend
// has no Maps client library. Static scan of the committed source, so a change that adds a second caller fails CI.
const root = resolve(dirname(fileURLToPath(import.meta.url)), "../..");
const src = join(root, "src");

function walk(dir: string): string[] {
  return readdirSync(dir).flatMap((name) => {
    const p = join(dir, name);
    return statSync(p).isDirectory() ? walk(p) : p.endsWith(".ts") ? [p] : [];
  });
}
const files = walk(src).map((p) => ({ path: relative(src, p).replaceAll("\\", "/"), text: readFileSync(p, "utf8") }));
const isRoutePreview = (path: string) => path === "routePreview.ts" || path.startsWith("routePreview/");

/** The code, not its comments. */
const code = (text: string) => text.replace(/\/\*[\s\S]*?\*\//g, "").replace(/^\s*\/\/.*$/gm, "");

describe("Maps boundary (#51)", () => {
  it("finds the sources it scans", () => {
    assert.ok(files.some((f) => f.path === "routePreview.ts") && files.length > 20);
  });

  it("only routePreview.ts and routePreview/ reference the Routes client or googleapis.com", () => {
    const offenders = files.filter((f) => !isRoutePreview(f.path) && /routesClient|googleapis\.com/i.test(code(f.text))).map((f) => f.path);
    assert.deepEqual(offenders, []);
  });

  it("the only files outside routePreview that import it take the draft-id pattern and nothing else", () => {
    // postSeries and sendRequest import DRAFT_ID_PATTERN (a regex) from routePreview.ts. Anything else added here is a new caller.
    const importers = files
      .filter((f) => !isRoutePreview(f.path) && f.path !== "index.ts")
      .flatMap((f) => [...code(f.text).matchAll(/import\s*(?:type\s*)?\{([^}]*)\}\s*from\s*["']\.\/routePreview(?:\/[^"']*)?(?:\.ts)?["']/g)].map((m) => ({ path: f.path, names: (m[1] as string).split(",").map((x) => x.trim()).filter(Boolean) })));
    for (const i of importers) assert.deepEqual(i.names, ["DRAFT_ID_PATTERN"], `${i.path} imports more than the draft-id pattern`);
    const anyImport = files.filter((f) => !isRoutePreview(f.path) && f.path !== "index.ts" && /from\s*["']\.\/routePreview/.test(code(f.text))).map((f) => f.path).sort();
    assert.deepEqual(anyImport, importers.map((i) => i.path).sort());
    assert.deepEqual(anyImport, ["postSeries.ts", "sendRequest.ts"]);
  });

  it("shared code never references route preview", () => {
    const shared = files.filter((f) => f.path.startsWith("shared/") && /routePreview|routesClient/.test(code(f.text))).map((f) => f.path);
    assert.deepEqual(shared, []);
  });

  it("package.json has no Maps client library", () => {
    const pkg = JSON.parse(readFileSync(join(root, "package.json"), "utf8")) as Record<string, Record<string, string> | undefined>;
    const names = ["dependencies", "devDependencies", "optionalDependencies", "peerDependencies"].flatMap((k) => Object.keys(pkg[k] ?? {}));
    const maps = names.filter((n) => /googleapis|google-maps|@googlemaps|maps-services|google-gax|@google-cloud\/(?:routing|maps|places)|@googlemaps\/routing/i.test(n));
    assert.deepEqual(maps, []);
  });
});
