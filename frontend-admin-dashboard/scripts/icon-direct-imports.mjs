// Build-only Vite plugin: turn icon-library BARREL imports into direct imports.
//
//   import { Plus, X as Close } from '@phosphor-icons/react';
//     -> import { Plus as Plus } from '@phosphor-icons/react/dist/csr/Plus';
//        import { X as Close } from '@phosphor-icons/react/dist/csr/X';
//
// Why: Rollup must LOAD AND PARSE every module a barrel re-exports before it can
// tree-shake any of them. @phosphor-icons/react's barrel is ~4,500 modules (csr +
// defs + ssr for ~1,500 icons), lucide-react's ~1,540, phosphor-react's ~1,050 —
// a third of the whole module graph (21k modules), whose ASTs Rollup keeps on the
// V8 heap (6+ GB at the end of the transform phase). The app only uses ~550 icons.
//
// What does NOT change: the module an icon name resolves to. The barrel re-exports
// `csr/Plus.es.js`; we import that same file. Same module, same instance, same
// output — Rollup just never has to read the other ~1,000 icons. Names we cannot map
// to a file (types, IconContext, `icons`, …) stay on the original barrel import, so
// nothing is dropped; a wrong mapping fails the build loudly ("is not exported by").
//
// Runs AFTER the TypeScript/JSX transform (enforce: 'post'), so it parses plain JS
// with Rollup's own parser (`this.parse`) — never a regex over source text, which
// could rewrite an `import { X } from 'lucide-react'` that sits inside a string.

import fs from 'node:fs';
import path from 'node:path';

/** @phosphor-icons/react: one file per icon at dist/csr/<Name>.es.js exporting <Name> and <Name>Icon. */
function phosphorIcons(root) {
    const dir = path.join(root, 'node_modules/@phosphor-icons/react/dist/csr');
    if (!fs.existsSync(dir)) return null;
    const stems = new Set(
        fs
            .readdirSync(dir)
            .filter((f) => f.endsWith('.es.js'))
            .map((f) => f.slice(0, -'.es.js'.length))
    );
    return (name) => {
        let stem = null;
        if (stems.has(name)) stem = name;
        else if (name.endsWith('Icon') && stems.has(name.slice(0, -'Icon'.length)))
            stem = name.slice(0, -'Icon'.length);
        return stem ? { from: `@phosphor-icons/react/dist/csr/${stem}`, named: name } : null;
    };
}

/** phosphor-react (v1): barrel lines `export { default as X } from './icons/X.esm.js'`. */
function phosphorReactV1(root) {
    const barrel = path.join(root, 'node_modules/phosphor-react/dist/index.esm.js');
    if (!fs.existsSync(barrel)) return null;
    const map = new Map();
    const re = /export \{ default as (\w+) \} from '\.\/icons\/([\w-]+)\.esm\.js';/g;
    for (const m of fs.readFileSync(barrel, 'utf8').matchAll(re)) map.set(m[1], m[2]);
    if (map.size === 0) return null;
    return (name) =>
        map.has(name)
            ? { from: `phosphor-react/dist/icons/${map.get(name)}.esm.js`, isDefault: true }
            : null;
}

/** lucide-react: barrel lines `export { default as A, default as B } from './icons/<kebab>.js'` (aliases included). */
function lucideIcons(root) {
    const barrel = path.join(root, 'node_modules/lucide-react/dist/esm/lucide-react.js');
    if (!fs.existsSync(barrel)) return null;
    const map = new Map();
    const lineRe = /export \{([^}]*)\} from '\.\/icons\/([^']+)\.js';/g;
    for (const m of fs.readFileSync(barrel, 'utf8').matchAll(lineRe)) {
        for (const n of m[1].matchAll(/default as (\w+)/g)) map.set(n[1], m[2]);
    }
    if (map.size === 0) return null;
    return (name) =>
        map.has(name)
            ? { from: `lucide-react/dist/esm/icons/${map.get(name)}.js`, isDefault: true }
            : null;
}

export function iconDirectImports() {
    /** @type {Map<string, (name: string) => ({from: string, named?: string, isDefault?: boolean} | null)>} */
    const resolvers = new Map();
    let rewrittenStatements = 0;
    let rewrittenSpecifiers = 0;
    let leftOnBarrel = new Map();

    return {
        name: 'icon-direct-imports',
        apply: 'build',
        enforce: 'post',
        configResolved(config) {
            const root = config.root;
            for (const [pkg, make] of [
                ['@phosphor-icons/react', phosphorIcons],
                ['phosphor-react', phosphorReactV1],
                ['lucide-react', lucideIcons],
            ]) {
                const r = make(root);
                if (r) resolvers.set(pkg, r);
            }
        },
        transform(code, id) {
            const file = id.split('?')[0];
            if (file.includes('node_modules') || !/\.[cm]?[jt]sx?$/.test(file)) return null;
            let any = false;
            for (const pkg of resolvers.keys()) {
                if (code.includes(pkg)) {
                    any = true;
                    break;
                }
            }
            if (!any) return null;

            let ast;
            try {
                ast = this.parse(code);
            } catch {
                return null; // not plain JS at this point — leave the file exactly as is
            }

            const edits = [];
            for (const node of ast.body) {
                if (node.type !== 'ImportDeclaration') continue;
                const pkg = node.source.value;
                const resolve = resolvers.get(pkg);
                if (!resolve) continue;
                // Only plain `import { a, b as c } from 'pkg'`. Namespace/default forms stay untouched.
                if (
                    node.specifiers.length === 0 ||
                    node.specifiers.some((s) => s.type !== 'ImportSpecifier')
                )
                    continue;

                const direct = [];
                const rest = [];
                for (const s of node.specifiers) {
                    const imported = s.imported.name ?? s.imported.value;
                    const local = s.local.name;
                    const hit = resolve(imported);
                    if (!hit) {
                        rest.push(imported === local ? imported : `${imported} as ${local}`);
                        leftOnBarrel.set(`${pkg}:${imported}`, (leftOnBarrel.get(`${pkg}:${imported}`) ?? 0) + 1);
                        continue;
                    }
                    direct.push(
                        hit.isDefault
                            ? `import ${local} from ${JSON.stringify(hit.from)};`
                            : `import { ${hit.named} as ${local} } from ${JSON.stringify(hit.from)};`
                    );
                }
                if (direct.length === 0) continue;

                let text = direct.join(' ');
                if (rest.length) text += ` import { ${rest.join(', ')} } from ${JSON.stringify(pkg)};`;
                // Keep line numbers of everything below this statement unchanged.
                const original = code.slice(node.start, node.end);
                text += '\n'.repeat((original.match(/\n/g) || []).length);
                edits.push([node.start, node.end, text]);
                rewrittenStatements++;
                rewrittenSpecifiers += direct.length;
            }
            if (edits.length === 0) return null;

            let out = code;
            for (let i = edits.length - 1; i >= 0; i--) {
                const [start, end, text] = edits[i];
                out = out.slice(0, start) + text + out.slice(end);
            }
            return { code: out, map: null };
        },
        buildEnd() {
            const left = [...leftOnBarrel.entries()].sort((a, b) => b[1] - a[1]);
            console.log(
                `[icon-direct-imports] rewrote ${rewrittenSpecifiers} icon imports in ${rewrittenStatements} statements; ` +
                    `${left.length} distinct names stayed on the barrel` +
                    (left.length ? ` (${left.slice(0, 8).map(([k, n]) => `${k}×${n}`).join(', ')})` : '')
            );
        },
    };
}
