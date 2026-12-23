/**
 * Checks a store build for anything App Review flags as hidden features (Guideline 2.5.19):
 * payment gateway code, other white-label apps' bundle ids / brand files, and (for an .ipa)
 * other brands' images in the native asset catalog and the wrong appId in capacitor.config.json.
 *
 *   node scripts/store-build/verify-store-build.mjs <dist dir | ios public dir | .ipa | .app> <appId>
 *
 * Exit code 1 on any error. The Vite plugin runs the same check on dist/ after every store build.
 */
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { execFileSync } from "node:child_process";
import { fileURLToPath } from "node:url";
import { brandPublicFiles, forbiddenPatterns, paymentHosts, sameBrand, warnBrandNames } from "./store-build.config.mjs";

const TEXT_EXT = new Set([".js", ".mjs", ".cjs", ".css", ".html", ".json", ".txt", ".webmanifest", ".svg", ".xml", ".map"]);

const escapeRe = (s) => s.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");

/** `{ appId: appName }` read from flavor.config.ts without compiling it (CLI use). */
export function readFlavorConfig(appRoot) {
    const src = fs.readFileSync(path.join(appRoot, "flavor.config.ts"), "utf8");
    const out = {};
    for (const m of src.matchAll(/"([\w.-]+)"\s*:\s*\{\s*appName:\s*"([^"]+)"/g)) out[m[1]] = { appName: m[2] };
    return out;
}

function walk(dir, files = []) {
    for (const e of fs.readdirSync(dir, { withFileTypes: true })) {
        const p = path.join(dir, e.name);
        if (e.isDirectory()) walk(p, files);
        else files.push(p);
    }
    return files;
}

/**
 * Scan a web bundle directory. Returns { errors, warnings } (arrays of strings).
 * @param {{ dir: string, appId: string, flavorConfig: Record<string, {appName: string}> }} o
 */
export function verifyWebDir({ dir, appId, flavorConfig }) {
    const errors = [];
    const warnings = [];
    const own = flavorConfig[appId];
    if (!own) return { errors: [`appId ${appId} is not in flavor.config.ts`], warnings };

    const otherIds = Object.entries(flavorConfig)
        .filter(([, v]) => !sameBrand(v.appName, own.appName))
        .map(([k]) => k);
    const otherNames = [...new Set(Object.values(flavorConfig).map((v) => v.appName))].filter((n) => !sameBrand(n, own.appName));

    const checks = [
        ...paymentHosts.map((h) => ({ id: `payment host ${h}`, re: new RegExp(escapeRe(h)) })),
        ...forbiddenPatterns,
        ...otherIds.map((id) => ({ id: `other app id ${id}`, re: new RegExp(`["'\`]${escapeRe(id)}["'\`]`) })),
    ];
    const warns = [...otherNames, ...warnBrandNames].map((n) => ({ id: `brand name "${n}"`, re: new RegExp(escapeRe(n)) }));

    const files = walk(dir);
    const rel = (p) => path.relative(dir, p);

    for (const [file, owner] of Object.entries(brandPublicFiles)) {
        if (!sameBrand(owner, own.appName) && fs.existsSync(path.join(dir, file))) errors.push(`other brand file: ${file} (${owner})`);
    }

    const hits = new Map(); // check id -> files
    const add = (map, id, f) => (map.get(id) ?? map.set(id, []).get(id)).push(f);
    const warnHits = new Map();
    for (const f of files) {
        if (!TEXT_EXT.has(path.extname(f).toLowerCase())) continue;
        const text = fs.readFileSync(f, "utf8");
        for (const c of checks) if (c.re.test(text)) add(hits, c.id, rel(f));
        for (const c of warns) if (c.re.test(text)) add(warnHits, c.id, rel(f));
    }
    for (const [id, fs_] of hits) errors.push(`${id}: ${fs_.slice(0, 4).join(", ")}${fs_.length > 4 ? ` (+${fs_.length - 4})` : ""}`);
    for (const [id, fs_] of warnHits) warnings.push(`${id}: ${fs_.slice(0, 3).join(", ")}${fs_.length > 3 ? ` (+${fs_.length - 3})` : ""}`);
    return { errors, warnings };
}

/** Native checks on an unpacked .app: asset catalog brand sets + capacitor.config.json appId. */
export function verifyIosApp({ app, appId }) {
    const errors = [];
    const warnings = [];
    const cap = path.join(app, "capacitor.config.json");
    if (fs.existsSync(cap)) {
        const capId = JSON.parse(fs.readFileSync(cap, "utf8")).appId;
        if (capId !== appId) errors.push(`capacitor.config.json appId is ${capId}, expected ${appId}`);
    }
    const car = path.join(app, "Assets.car");
    if (fs.existsSync(car)) {
        try {
            const info = JSON.parse(execFileSync("xcrun", ["assetutil", "--info", car], { encoding: "utf8", maxBuffer: 64 << 20 }));
            const names = [...new Set(info.map((x) => x.Name).filter(Boolean))];
            const brandSplash = names.filter((n) => /Splash$/.test(n) && n !== "Splash");
            const brandIcon = names.filter((n) => /Icon$/.test(n) && n !== "AppIcon");
            if (brandSplash.length > 1) errors.push(`asset catalog has ${brandSplash.length} brand splash sets: ${brandSplash.join(", ")}`);
            if (brandIcon.length > 1) errors.push(`asset catalog has ${brandIcon.length} brand icon sets: ${brandIcon.join(", ")}`);
        } catch (e) {
            warnings.push(`could not read Assets.car (${e.message.split("\n")[0]})`);
        }
    }
    return { errors, warnings };
}

function report({ errors, warnings }, label) {
    for (const w of warnings) console.warn(`[store-build] warn  ${w}`);
    for (const e of errors) console.error(`[store-build] ERROR ${e}`);
    console.log(`[store-build] ${label}: ${errors.length} error(s), ${warnings.length} warning(s)`);
}

// ---- CLI ----
// Compare real paths: run as /tmp/… on macOS, argv[1] keeps the /tmp symlink while
// import.meta.url is /private/tmp/…, and a plain compare silently skipped the whole check.
const isCli = () => {
    if (!process.argv[1]) return false;
    try {
        return fs.realpathSync(fileURLToPath(import.meta.url)) === fs.realpathSync(process.argv[1]);
    } catch {
        return false;
    }
};
if (isCli()) {
    const [target, appId] = process.argv.slice(2);
    if (!target || !appId) {
        console.error("usage: verify-store-build.mjs <dir | .ipa | .app> <appId>");
        process.exit(2);
    }
    const appRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "../..");
    const flavorConfig = readFlavorConfig(appRoot);
    let app = null;
    let webDir = path.resolve(target);
    if (target.endsWith(".ipa")) {
        const tmp = fs.mkdtempSync(path.join(os.tmpdir(), "store-verify-"));
        execFileSync("unzip", ["-q", target, "-d", tmp]);
        const payload = path.join(tmp, "Payload");
        app = path.join(payload, fs.readdirSync(payload).find((n) => n.endsWith(".app")));
    } else if (target.endsWith(".app")) {
        app = path.resolve(target);
    }
    if (app) webDir = path.join(app, "public");
    const web = verifyWebDir({ dir: webDir, appId, flavorConfig });
    const native = app ? verifyIosApp({ app, appId }) : { errors: [], warnings: [] };
    const all = { errors: [...web.errors, ...native.errors], warnings: [...web.warnings, ...native.warnings] };
    report(all, app ? path.basename(app) : webDir);
    process.exit(all.errors.length ? 1 : 0);
}

export { report };
