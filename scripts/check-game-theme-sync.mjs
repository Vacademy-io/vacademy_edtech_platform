#!/usr/bin/env node
/**
 * Game Show theme engine sync checker.
 *
 * The admin dashboard (presenter) and engage-client (learner phones) each carry a copy of the
 * shared Game Show theme + sound engine (separate Vite apps, no shared package). The admin
 * folder is canonical; the engage-client folder must be byte-identical (every file, both ways).
 *
 *   canonical: frontend-admin-dashboard/src/components/common/slides/game-theme/
 *   copy:      engage-client/src/game-theme/
 *
 * Usage:
 *   node scripts/check-game-theme-sync.mjs               # check the working tree (CI)
 *   node scripts/check-game-theme-sync.mjs --staged      # check what is staged (pre-commit)
 *   node scripts/check-game-theme-sync.mjs --fix         # copy canonical → copy (refuses if a
 *                                                        # drifted copy file is newer: pass
 *                                                        # --force, or --from-copy to go the other way)
 *
 * Exit codes: 0 = in sync (or fixed), 2 = drift found / fix refused.
 */

import { execFileSync } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const CANONICAL = 'frontend-admin-dashboard/src/components/common/slides/game-theme';
const COPY = 'engage-client/src/game-theme';

const args = new Set(process.argv.slice(2));
const fix = args.has('--fix');
const staged = args.has('--staged');
const force = args.has('--force');
const fromCopy = args.has('--from-copy');

function listFiles(relDir) {
    const abs = path.join(ROOT, relDir);
    const out = [];
    const walk = (dir) => {
        if (!fs.existsSync(dir)) return;
        for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
            if (entry.name === '.DS_Store') continue;
            const p = path.join(dir, entry.name);
            if (entry.isDirectory()) walk(p);
            else if (entry.isFile()) out.push(path.relative(abs, p).split(path.sep).join('/'));
        }
    };
    walk(abs);
    return out.sort();
}

/** Staged blobs: Map<relativePath, sha> for one folder, from the git index. */
function stagedBlobs(relDir) {
    const raw = execFileSync('git', ['ls-files', '--stage', '-z', '--', `${relDir}/`], {
        cwd: ROOT,
        encoding: 'utf8',
        maxBuffer: 16 * 1024 * 1024,
    });
    const map = new Map();
    for (const rec of raw.split('\0')) {
        if (!rec) continue;
        const tab = rec.indexOf('\t');
        const [, sha] = rec.slice(0, tab).split(' ');
        const file = rec.slice(tab + 1);
        if (path.basename(file) === '.DS_Store') continue;
        map.set(file.slice(relDir.length + 1), sha);
    }
    return map;
}

function report(problems, label) {
    if (problems.length === 0) {
        console.log(`game-theme sync (${label}): clean ✓`);
        process.exit(0);
    }
    for (const p of problems) console.error(p);
    console.error(
        `\ngame-theme sync (${label}): ${problems.length} problem(s). The two folders must be byte-identical.` +
            `\n  canonical: ${CANONICAL}/\n  copy:      ${COPY}/` +
            `\nRun: node scripts/check-game-theme-sync.mjs --fix   (then stage both folders)`
    );
    process.exit(2);
}

if (staged) {
    const a = stagedBlobs(CANONICAL);
    const b = stagedBlobs(COPY);
    const names = new Set([...a.keys(), ...b.keys()]);
    const problems = [];
    for (const n of [...names].sort()) {
        if (!a.has(n)) problems.push(`MISSING in canonical (staged): ${CANONICAL}/${n}`);
        else if (!b.has(n)) problems.push(`MISSING in copy (staged): ${COPY}/${n}`);
        else if (a.get(n) !== b.get(n)) problems.push(`DRIFT (staged): ${n}`);
    }
    report(problems, 'staged');
}

const srcDir = fromCopy ? COPY : CANONICAL;
const dstDir = fromCopy ? CANONICAL : COPY;
const srcFiles = listFiles(srcDir);
const dstFiles = listFiles(dstDir);
const all = [...new Set([...srcFiles, ...dstFiles])].sort();
const problems = [];
const plan = [];

for (const n of all) {
    const s = path.join(ROOT, srcDir, n);
    const d = path.join(ROOT, dstDir, n);
    const sx = fs.existsSync(s);
    const dx = fs.existsSync(d);
    if (sx && !dx) {
        problems.push(`MISSING: ${dstDir}/${n}`);
        plan.push({ op: 'copy', s, d, n });
    } else if (!sx && dx) {
        problems.push(`EXTRA: ${dstDir}/${n} (not in ${srcDir})`);
        plan.push({ op: 'delete', d, n });
    } else if (!fs.readFileSync(s).equals(fs.readFileSync(d))) {
        const newer = fs.statSync(d).mtimeMs > fs.statSync(s).mtimeMs;
        problems.push(`DRIFT: ${n}${newer ? `  (the ${dstDir} file is newer)` : ''}`);
        plan.push({ op: 'copy', s, d, n, newer });
    }
}

if (!fix) report(problems, 'working tree');

const risky = plan.filter((p) => p.newer || p.op === 'delete');
if (risky.length && !force) {
    for (const p of risky) {
        console.error(
            p.op === 'delete'
                ? `REFUSED: would delete ${dstDir}/${p.n}`
                : `REFUSED: ${dstDir}/${p.n} is newer than ${srcDir}/${p.n} (edited on the copy side?)`
        );
    }
    console.error(`\nNothing changed. Re-run with --force to overwrite${fromCopy ? '' : ', or --from-copy to sync the other way'}.`);
    process.exit(2);
}

for (const p of plan) {
    if (p.op === 'copy') {
        fs.mkdirSync(path.dirname(p.d), { recursive: true });
        fs.copyFileSync(p.s, p.d);
        console.log(`synced: ${dstDir}/${p.n}`);
    } else {
        fs.rmSync(p.d);
        console.log(`deleted: ${dstDir}/${p.n}`);
    }
}
console.log(`game-theme sync: ${plan.length} file(s) fixed ✓`);
process.exit(0);
