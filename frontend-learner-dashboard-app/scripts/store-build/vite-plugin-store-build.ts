/**
 * Vite plugin for Apple store builds (iOS, Mac App Store). Off unless VITE_STORE_APP_ID is set.
 * What it does and why: see store-build.config.mjs and README.md next to this file.
 */
import fs from "node:fs";
import path from "node:path";
import type { Plugin, ResolvedConfig } from "vite";
import {
    brandPublicFiles,
    paymentHosts,
    stripModules,
    stubPackages,
    webOnlyPublicPaths,
} from "./store-build.config.mjs";
import { report, verifyWebDir } from "./verify-store-build.mjs";

type FlavorConfig = Record<string, { appName: string } & Record<string, unknown>>;

const INERT_ID = "virtual:store-build-inert";
const RESOLVED_INERT_ID = "\0" + INERT_ID;

/** Runtime for the stand-ins. Everything here is harmless to call, render or destructure. */
const INERT_RUNTIME = `
import { createContext } from "react";
const handler = {
  get(_t, p) {
    if (p === Symbol.toPrimitive || p === "toString" || p === "valueOf") return () => "";
    if (p === Symbol.iterator) return function* () {};
    if (p === "then" || p === "$$typeof" || p === "prototype") return undefined;
    if (p === "length") return 0;
    return inert;
  },
  apply() { return null; },
  construct() { return inert; },
  has() { return false; },
};
export const inert = new Proxy(function () {}, handler);
export const nullComponent = () => null;
export const passthrough = (props) => (props && props.children !== undefined ? props.children : null);
export const nullHook = () => null;
export const inertHook = () => inert;
export const asyncNull = () => Promise.resolve(null);
export const makeContext = () => createContext(undefined);
`;

/** Which stand-in an export gets, from its name. */
function standIn(name: string, isPackage: boolean): string {
    if (name === "default") return "nullComponent";
    if (/Context$/.test(name)) return "makeContext()";
    if (/(Provider|Wrapper|Elements)$/.test(name)) return "passthrough";
    if (/^use[A-Z]/.test(name)) return isPackage ? "nullHook" : "inertHook";
    if (/^[A-Z0-9_]+$/.test(name)) return "inert";
    if (/^[A-Z]/.test(name)) return "nullComponent";
    return isPackage ? "asyncNull" : "inert";
}

/* eslint-disable @typescript-eslint/no-explicit-any */
function exportNames(ast: any, id: string, reExports: string[] | null): string[] {
    const names = new Set<string>();
    const fromPattern = (p: any) => {
        if (!p) return;
        if (p.type === "Identifier") names.add(p.name);
        else if (p.type === "ObjectPattern") p.properties.forEach((x: any) => fromPattern(x.value ?? x.argument));
        else if (p.type === "ArrayPattern") p.elements.forEach(fromPattern);
        else if (p.type === "RestElement") fromPattern(p.argument);
        else if (p.type === "AssignmentPattern") fromPattern(p.left);
    };
    for (const node of ast.body) {
        if (node.type === "ExportDefaultDeclaration") names.add("default");
        else if (node.type === "ExportNamedDeclaration") {
            const d = node.declaration;
            if (d?.type === "VariableDeclaration") d.declarations.forEach((x: any) => fromPattern(x.id));
            else if (d?.id) names.add(d.id.name);
            for (const s of node.specifiers ?? []) names.add(s.exported.name ?? s.exported.value);
        } else if (node.type === "ExportAllDeclaration") {
            if (node.exported) names.add(node.exported.name ?? node.exported.value);
            // Inside a stubbed package the re-exported file is stubbed too, so keep the line.
            else if (reExports) reExports.push(node.source.value);
            else throw new Error(`[store-build] cannot stub ${id}: it has "export * from '${node.source.value}'" — export the names explicitly`);
        }
    }
    return [...names];
}
/* eslint-enable @typescript-eslint/no-explicit-any */

const normalize = (p: string) => p.split(path.sep).join("/");

export function storeBuild(opts: { appId?: string; root: string; flavorConfig: FlavorConfig }): Plugin {
    const { appId, root, flavorConfig } = opts;
    if (!appId) return { name: "store-build-off" };

    const own = flavorConfig[appId];
    if (!own) throw new Error(`[store-build] VITE_STORE_APP_ID=${appId} has no entry in flavor.config.ts`);

    const srcDir = path.join(root, "src");
    const stripSet = new Set<string>();
    for (const rel of stripModules) {
        const abs = path.join(srcDir, rel);
        if (!fs.existsSync(abs)) throw new Error(`[store-build] stripModules lists ${rel}, which no longer exists — update store-build.config.mjs`);
        stripSet.add(normalize(abs));
    }
    const packageDirs = stubPackages.map((p) => `/node_modules/${p}/`);
    const flavorFile = normalize(path.join(root, "flavor.config.ts"));
    const hostRe = new RegExp(
        `(["'\`])https?://(?:${paymentHosts.map((h) => h.replace(/\./g, "\\.")).join("|")})[^"'\`]*\\1`,
        "g"
    );
    const keptFlavor = Object.fromEntries(Object.entries(flavorConfig).filter(([k]) => k === appId));

    let config: ResolvedConfig;
    let stubbed = 0;
    let neutralized = 0;

    return {
        name: "store-build",
        enforce: "post",
        apply: "build",
        configResolved(c) {
            config = c;
            console.log(`[store-build] ON for ${appId} (${own.appName})`);
        },
        resolveId(source) {
            return source === INERT_ID ? RESOLVED_INERT_ID : null;
        },
        load(id) {
            return id === RESOLVED_INERT_ID ? INERT_RUNTIME : null;
        },
        transform(code, rawId) {
            const id = normalize(rawId.split("?")[0]);
            if (id === flavorFile) {
                return { code: `export const flavorConfig = ${JSON.stringify(keptFlavor)};\n`, map: null };
            }
            const isPackage = packageDirs.some((d) => id.includes(d));
            if (isPackage || stripSet.has(id)) {
                const reExports: string[] = [];
                const names = exportNames(this.parse(code), id, isPackage ? reExports : null);
                const lines = reExports.map((src) => `export * from ${JSON.stringify(src)};`);
                lines.push(...names.map((n) =>
                    n === "default"
                        ? `export default ${standIn(n, isPackage)};`
                        : `export const ${n} = ${standIn(n, isPackage)};`
                ));
                stubbed++;
                return {
                    code: `import { inert, nullComponent, passthrough, nullHook, inertHook, asyncNull, makeContext } from "${INERT_ID}";\n${lines.join("\n")}\n`,
                    map: null,
                };
            }
            if (id.startsWith(normalize(srcDir) + "/") && hostRe.test(code)) {
                hostRe.lastIndex = 0;
                neutralized++;
                return { code: code.replace(hostRe, (_m, q) => `${q}about:blank${q}`), map: null };
            }
            return null;
        },
        closeBundle() {
            const outDir = path.resolve(config.root, config.build.outDir);
            if (!fs.existsSync(path.join(outDir, "index.html"))) return; // failed build, nothing to check
            for (const [file, owner] of Object.entries(brandPublicFiles)) {
                if (owner !== own.appName) fs.rmSync(path.join(outDir, file), { force: true });
            }
            for (const p of webOnlyPublicPaths) fs.rmSync(path.join(outDir, p), { recursive: true, force: true });
            console.log(`[store-build] stubbed ${stubbed} modules, blanked gateway URLs in ${neutralized} modules`);
            const result = verifyWebDir({ dir: outDir, appId, flavorConfig });
            report(result, outDir);
            fs.writeFileSync(
                path.join(root, "node_modules", ".store-build-result.json"),
                JSON.stringify({ appId, at: new Date().toISOString(), ...result }, null, 2)
            );
            if (result.errors.length) {
                throw new Error(`[store-build] ${result.errors.length} forbidden item(s) in the store bundle — see above`);
            }
        },
    };
}
