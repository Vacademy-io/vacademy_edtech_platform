/**
 * Turns Virtual Labs experiments (github.com/virtual-labs, AGPL-3.0) into lesson pages.
 * usage: NODE_PATH=... node tools/build_vlabs.mjs <projects folder> <list.json> <out folder> <outside files cache> [items.json]
 * list.json: [{repo, title, lab, labUrl}]. Each page shows the aim, theory, steps and quizzes in our own layout and runs the
 * simulation as published, apart from the changes README.md lists. Nothing is loaded from other sites.
 */
import { createRequire } from 'node:module';
import { existsSync, mkdirSync, readdirSync, readFileSync, rmSync, statSync, writeFileSync, copyFileSync } from 'node:fs';
import { dirname, extname, join, normalize, posix, relative, resolve } from 'node:path';
const need = createRequire(process.env.NODE_PATH.split(':')[0] + '/x.js');
const MarkdownIt = need('markdown-it'), katex = need('katex'), clean = need('sanitize-html'), esbuild = need('esbuild'), postcss = need('postcss');
const [SRC, LIST, OUT, CACHE, ITEMS] = process.argv.slice(2).map((p) => resolve(p));
const SHARED = join(SRC, '../ph3/assets'); // github.com/virtual-labs/ph3-lab-mgmt: files their own build adds to every experiment
// a few files are saved as UTF-16; read as UTF-8 they turn to rubbish
const read = (f) => { const b = readFileSync(f); return (b[0] === 0xFF && b[1] === 0xFE ? b.toString('utf16le') : b.toString('utf8')).replace(/^\uFEFF/, ''); };
// some experiments move between their steps through the page around them, which a lesson does not allow: they move themselves instead
const stay = (t) => t.replace(/\b(?:window\.)?(?:parent|top)\.(?:window\.)?location\b/g, 'window.location');
const esc = (s) => String(s).replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' })[c]);
const isFile = (f) => existsSync(f) && statSync(f).isFile();
const CDN = 'https://d1om4dxj9e7kkd.cloudfront.net';
const LOCK = `<meta http-equiv="Content-Security-Policy" content="default-src ${CDN} 'unsafe-inline' 'unsafe-eval' data: blob:; frame-src ${CDN} data: blob: https://www.youtube.com https://www.youtube-nocookie.com">`;
// Charts that need a paid licence for commercial use, plug-ins browsers dropped, and tools that only work with a server.
// Many pages load such a file and never use it: the third entry says how a use would look.
const BARRED = [[/highcharts|highstock/i, 'Highcharts', /new Highcharts|Highcharts\.(chart|stockChart|mapChart)\b|\.highcharts\(/], [/canvasjs/i, 'CanvasJS', /CanvasJS/], [/syncfusion|\bej2?\b/i, 'Syncfusion', /\.ej[A-Z]\w*\(|new ej\./], [/fusioncharts/i, 'FusionCharts', /FusionCharts/i], [/amcharts/i, 'amCharts', /\bam[45]\w*\.|AmCharts/], [/kendo\.(all|ui)/i, 'Kendo', /kendo/i], [/anychart/i, 'AnyChart', /anychart/i], [/gstatic\.com\/charts|google\.com\/jsapi/i, 'Google Charts from Google', /google\.(charts|visualization|load)/]];
const DROP = /html5shi[mv]|countapi|googletagmanager|google-analytics|polyfill\.io|disqus|apis\.google\.com|platform\.twitter|connect\.facebook|hotjar|recaptcha|iubenda|svc-rating|cdn\.vlabs\.ac\.in|livereload/i;
const JUNK = new Set(['.exe', '.psxprj', '.swf', '.map', '.zip', '.rar', '.7z', '.fla', '.psd', '.ai', '.jar', '.avi', '.bak', '.db', '.md', '.tif', '.tiff', '.tscproj', '.xlsx', '.xls', '.docx', '.doc', '.pptx', '.ppt', '.log', '.scss', '.less', '.ts', '.tsx', '.jsx', '.php', '.py', '.class', '.java', '.blend', '.as', '.yml', '.lock', '.sh', '.bat', '.eap', '.gitignore', '.ds_store', '.ok', '.pdf']);
const DATA = new Set(['.json', '.csv', '.tsv', '.txt', '.glb', '.gltf', '.obj', '.mtl', '.stl', '.fbx', '.wasm', '.xml', '.bin', '.hdr', '.ply', '.pdb', '.dat', '.data', '.svg', '.po', '.geojson', '.topojson', '.yaml', '.glsl', '.vert', '.frag', '.ttf']);
const MEDIA = new Set(['.png', '.jpg', '.jpeg', '.gif', '.webp', '.mp3', '.wav', '.ogg']);

// ---------- outside files: fetched once, kept beside the pages ----------
const cached = new Map();
// Addresses that no longer answer, and where the same file is kept now.
const MOVED = [[/3dmol\.csb\.pitt\.edu\/build\/.*\.js/i, 'https://cdn.jsdelivr.net/npm/3dmol@2.4.2/build/3Dmol-min.js'], [/kit\.fontawesome\.com/, 'https://cdnjs.cloudflare.com/ajax/libs/font-awesome/5.15.4/js/all.min.js'], [/canvg\/3\.0\.0/, 'https://cdn.jsdelivr.net/npm/canvg@3.0.10/lib/umd.js'], [/googlecode\.com.*jquery-1\.4\.2/, 'https://code.jquery.com/jquery-1.4.2.js'], [/googlecode\.com.*effects\.core/, 'https://code.jquery.com/ui/1.8.24/jquery-ui.js'], [/googlecode\.com.*\.css|jquery-ui\.csss/, 'https://code.jquery.com/ui/1.8.24/themes/base/jquery-ui.css'], [/code\.getmdl\.io\/1\.3\.0\/.*\.js/, 'https://cdn.jsdelivr.net/npm/material-design-lite@1.3.0/material.min.js'], [/code\.getmdl\.io\/1\.3\.0\/.*\.css/, 'https://cdn.jsdelivr.net/npm/material-design-lite@1.3.0/material.min.css'], [/themes\/base\/jquery-ui\.css/, 'https://code.jquery.com/ui/1.12.1/themes/base/jquery-ui.css']];
const MJ = `${process.env.NODE_PATH.split(':')[0]}/mathjax/es5`;
async function grab(url) {
  if (url.startsWith('//')) url = 'https:' + url;
  url = MOVED.find(([r]) => r.test(url))?.[1] ?? url;
  url = url.replace(/^http:/, 'https:').replace(/&amp;/g, '&').replace(/#.*$/, '');
  if (!cached.has(url)) cached.set(url, (async () => {
    const u = new URL(url); let name = u.host + '/' + (u.pathname.slice(1) + (u.search ? '_' + u.search.slice(1) : '')).replace(/\//g, '__').replace(/[^\w.@-]+/g, '_').slice(0, 180) || 'index'; if (name.endsWith('/')) name += 'index';
    const at = join(CACHE, name), miss = at + '.missing';
    if (existsSync(miss)) return null;
    if (!isFile(at)) {
      for (let n = 1; ; n++) {
        try {
          const r = await fetch(url, { signal: AbortSignal.timeout(60000), headers: { 'user-agent': 'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 Chrome/130 Safari/537.36' } });
          mkdirSync(dirname(at), { recursive: true });
          if (!r.ok || /text\/html/.test(r.headers.get('content-type') ?? '')) { if (r.status >= 500 && n < 3) continue; writeFileSync(miss, String(r.status)); return null; }
          writeFileSync(at + '.url', r.url); writeFileSync(at, Buffer.from(await r.arrayBuffer())); break;
        } catch (e) { if (n >= 3) { mkdirSync(dirname(at), { recursive: true }); writeFileSync(miss, String(e)); return null; } }
      }
    }
    return { at, name, url: existsSync(at + '.url') ? read(at + '.url') : url };
  })());
  return cached.get(url);
}
const FONT = { woff2: 'font/woff2', woff: 'font/woff', ttf: 'font/ttf', otf: 'font/otf', svg: 'image/svg+xml', png: 'image/png', gif: 'image/gif', jpg: 'image/jpeg', jpeg: 'image/jpeg' };
/** Style sheet with its fonts inside: a font is refused in a locked-down frame when it comes as a separate file. */
async function css(text, from, warn) {
  let root; try { root = postcss.parse(text); } catch { return text; }
  const jobs = [];
  root.walkAtRules('import', (r) => { const m = /(?:url\()?\s*["']?([^"')\s]+)/.exec(r.params); if (!m) return; jobs.push((async () => { const got = await from(m[1]); if (got) { r.replaceWith(postcss.parse(await css(got.bytes.toString('utf8'), got.from, warn))); } else if (/^(https?:)?\/\//.test(m[1])) r.remove(); })()); });
  root.walkAtRules('font-face', (r) => r.walkDecls('src', (d) => { jobs.push((async () => {
    const all = [...d.value.matchAll(/url\(\s*["']?([^"')]+)["']?\s*\)/g)].map((m) => m[1]).filter((u) => !u.startsWith('data:'));
    const best = all.find((u) => /\.woff2/i.test(u)) ?? all.find((u) => /\.woff/i.test(u)) ?? all.find((u) => /\.(ttf|otf)/i.test(u)) ?? all[0]; if (!best) return;
    const got = await from(/^(https?:)?\/\//.test(best) ? best.replace(/#.*$/, '') : best.replace(/[?#].*$/, '')); if (!got) { warn('font missing'); return; }
    d.value = `url(data:${FONT[(/\.(\w+)(?:[?#].*)?$/.exec(best) ?? [])[1]?.toLowerCase()] ?? 'font/woff2'};base64,${got.bytes.toString('base64')})`;
  })()); }));
  root.walkDecls((d) => { if (d.parent.name === 'font-face' || !/url\(/.test(d.value)) return; const m = (from.web ? /url\(\s*["']?((?!data:|#)[^"')]+)["']?\s*\)/ : /url\(\s*["']?((?:https?:)?\/\/[^"')]+)["']?\s*\)/).exec(d.value); if (!m) return; jobs.push((async () => { const got = await from(m[1]); if (got && got.bytes.length < 3e6) d.value = d.value.replace(m[0], `url(data:${FONT[(/\.(\w+)(?:[?#].*)?$/.exec(m[1]) ?? [])[1]?.toLowerCase()] ?? 'image/png'};base64,${got.bytes.toString('base64')})`); })()); });
  await Promise.all(jobs);
  return root.toString();
}
const fromWeb = (base) => Object.assign(async (u) => { if (u.startsWith('data:')) return null; const got = await grab(new URL(u, base).href); return got && { bytes: readFileSync(got.at), from: fromWeb(got.url) }; }, { web: true });
const made = new Map();
/** Puts an outside file under _lib/ and answers its path there. */
function lib(url) {
  if (/mathjax/i.test(url) && /\.js/i.test(url)) return '_lib/mathjax/tex-mml-svg.js';
  const ours = /exp-iiith\.vlabs\.ac\.in\/styles\/(instruction-box\.js|common-styles\.css)/.exec(url); if (ours) { const to = `_lib/vlabs/${ours[1]}`; mkdirSync(join(OUT, '_lib/vlabs'), { recursive: true }); copyFileSync(join(SHARED, ours[1].endsWith('.js') ? 'js' : 'css', ours[1]), join(OUT, to)); return to; }
  if (!made.has(url)) made.set(url, (async () => {
    const got = await grab(url); if (!got) return null;
    const sheet = /\.css|fonts\.googleapis/.test(got.name), name = '_lib/' + got.name + (sheet && !got.name.endsWith('.css') ? '.css' : !/\.\w{2,5}$/.test(got.name) ? '.js' : '');
    mkdirSync(dirname(join(OUT, name)), { recursive: true });
    if (sheet) writeFileSync(join(OUT, name), await css(read(got.at), fromWeb(got.url), () => {})); else writeFileSync(join(OUT, name), /\.js$/.test(name) ? read(got.at).replace(/\/\/[#@] sourceMappingURL=.*/g, '') : readFileSync(got.at));
    const ext = extname(name).toLowerCase(); if ((DATA.has(ext) || MEDIA.has(ext)) && statSync(got.at).size < 25e6) writeFileSync(join(OUT, name) + '.vl.js', `VL.put("${readFileSync(got.at).toString('base64')}")`);
    return name;
  })());
  return made.get(url);
}

// ---------- text ----------
const md = new MarkdownIt({ html: true, linkify: true, typographer: false });
const MATH = /\$\$([\s\S]+?)\$\$|\\\[([\s\S]+?)\\\]|\\\(([\s\S]+?)\\\)|\$(?!\d[\d,.]*\s)((?:\\.|[^$\\\n]){1,400}?)\$(?!\d)/g;
function words(text, ctx, dir) {
  const sums = [], keep = [];
  text = text.replace(/\r\n?/g, '\n').replace(/^---\n[\s\S]*?\n---\n/, '').replace(/```(?:math|latex)\n([\s\S]*?)```/g, (_, m) => `$$${m}$$`)
    .replace(/```[\s\S]*?```|`[^`\n]+`/g, (m) => `\u0002${keep.push(m) - 1}\u0002`)
    .replace(MATH, (all, a, b, c, d) => {
      const tex = (a ?? b ?? c ?? d).replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&amp;/g, '&').replace(/<br\s*\/?>/g, ' ').trim(); if (!tex) return all;
      if (d !== undefined && !/[\\^_{}=+\-*/<>()]/.test(tex) && /\s/.test(tex)) return all; // "$5 and $"
      try { const html = katex.renderToString(tex, { output: 'mathml', displayMode: a !== undefined || b !== undefined, throwOnError: true, strict: false, trust: false }); return `\u0001${sums.push(html) - 1}\u0001`; }
      catch { ctx.note('formula left as text'); return `\u0001${sums.push(`<code>${esc(tex)}</code>`) - 1}\u0001`; }
    }).replace(/\u0002(\d+)\u0002/g, (_, n) => keep[n]);
  text = text.replace(/<image\b/gi, '<img').replace(/^(#{1,6})([^#\s])/gm, '$1 $2');
  const html = clean(md.render(text), {
    allowedTags: ['h1', 'h2', 'h3', 'h4', 'h5', 'h6', 'p', 'br', 'hr', 'ul', 'ol', 'li', 'b', 'strong', 'i', 'em', 'u', 's', 'sub', 'sup', 'small', 'blockquote', 'pre', 'code', 'table', 'thead', 'tbody', 'tfoot', 'tr', 'td', 'th', 'caption', 'img', 'a', 'div', 'span', 'center', 'figure', 'figcaption', 'video', 'source', 'audio', 'iframe', 'dl', 'dt', 'dd', 'details', 'summary'],
    allowedAttributes: { a: ['href', 'target', 'rel'], img: ['src', 'alt', 'width', 'loading'], iframe: ['src', 'title', 'allow', 'allowfullscreen', 'class'], video: ['src', 'controls', 'preload'], audio: ['src', 'controls'], source: ['src', 'type'], ol: ['start', 'type'], td: ['colspan', 'rowspan', 'style'], th: ['colspan', 'rowspan', 'style'], p: ['style'], div: ['style'], h1: ['style'], h2: ['style'], h3: ['style'] },
    allowedStyles: { '*': { 'text-align': [/^(left|right|center)$/] } }, allowedSchemes: ['http', 'https', 'mailto'], nonTextTags: ['script', 'style', 'textarea', 'option', 'noscript', 'title'],
    transformTags: {
      h1: 'h3', h2: 'h3', h3: 'h4',
      a: (t, a) => { const to = a.href ?? ''; if (/^https?:/.test(to)) return { tagName: 'a', attribs: { href: to, target: '_blank', rel: 'noopener' } }; return { tagName: 'span', attribs: {} }; },
      img: (t, a) => { const to = place(a.src, ctx, dir); if (!to) return { tagName: 'span', attribs: {} }; const w = /^\d+(px)?$/.test(a.width ?? '') ? { width: parseInt(a.width) } : {}; return { tagName: 'img', attribs: { src: to, alt: a.alt ?? '', loading: 'lazy', ...w } }; },
      video: (t, a) => { const to = a.src ? place(a.src, ctx, dir) : null; return { tagName: 'video', attribs: { ...(to ? { src: to } : {}), controls: '', preload: 'metadata' } }; },
      audio: (t, a) => { const to = a.src ? place(a.src, ctx, dir) : null; return { tagName: 'audio', attribs: { ...(to ? { src: to } : {}), controls: '' } }; },
      source: (t, a) => { const to = place(a.src, ctx, dir); return to ? { tagName: 'source', attribs: { src: to, ...(a.type ? { type: a.type } : {}) } } : { tagName: 'span', attribs: {} }; },
      iframe: (t, a) => { const m = /(?:youtube(?:-nocookie)?\.com\/(?:embed\/|watch\?v=|v\/)|youtu\.be\/)(?!videoseries)([\w-]{11})/.exec(a.src ?? ''); if (!m) { ctx.note('frame left out'); return { tagName: 'span', attribs: {} }; } const s = /[?&]start=(\d+)/.exec(a.src); ctx.youtube = true; return { tagName: 'iframe', attribs: { class: 'tube', src: `https://www.youtube-nocookie.com/embed/${m[1]}${s ? `?start=${s[1]}` : ''}`, title: 'Video', allowfullscreen: '', allow: 'fullscreen; picture-in-picture' } }; },
    },
  });
  return html.replace(/\u0001(\d+)\u0001/g, (_, n) => sums[n]).replace(/<(p|div|span)[^>]*>\s*<\/\1>/g, '');
}
/** Where a picture named in a text lives in the published page; capital letters are forgiven. */
function place(src, ctx, dir) {
  if (!src) return null;
  if (/^data:image/.test(src)) return src;
  if (/^(https?:)?\/\//.test(src)) { ctx.later.push(src); return `\u0003${src}\u0003`; }
  let p; try { p = decodeURIComponent(src.replace(/[?#].*$/, '')); } catch { p = src; }
  for (const base of [dir, ctx.home]) { const f = sameName(normalize(join(base, p.replace(/^\/+/, '')))); if (f && f.startsWith(ctx.home)) { ctx.used.add(f); return 'e/' + relative(ctx.home, f).split('/').map(encodeURIComponent).join('/'); } }
  ctx.note('picture missing'); return null;
}
const dirs = new Map(), listing = (d) => { if (!dirs.has(d)) dirs.set(d, existsSync(d) && statSync(d).isDirectory() ? readdirSync(d) : []); return dirs.get(d); };
function sameName(f) { if (isFile(f) && listing(dirname(f)).includes(f.split('/').pop())) return f; let at = '/'; for (const part of f.split('/').filter(Boolean)) { const all = listing(at), hit = all.includes(part) ? part : all.find((x) => x.toLowerCase() === part.toLowerCase()); if (!hit) return null; at = join(at, hit); } return isFile(at) ? at : null; }

function quiz(file, ctx) {
  let j; try { j = JSON.parse(read(file).replace(/,(\s*[\]}])/g, '$1')); } catch { ctx.note('quiz unreadable'); return null; }
  const list = Array.isArray(j) ? j : j.questions ?? []; const out = [];
  for (const q of list) {
    const right = String(q.correctAnswer ?? '').trim(), keys = Object.keys(q.answers ?? {}).filter((k) => String(q.answers[k] ?? '').trim());
    const hit = keys.find((k) => k === right) ?? keys.find((k) => k.toLowerCase() === right.toLowerCase());
    const ask = String(q.question ?? '').replace(/^\s*(?:Q(?:uestion)?\s*[.:]?\s*)?\d{1,2}\s*[.)•:-]+\s*(?=\D)/i, '').trim();
    if (!ask || keys.length < 2 || !hit || /^(question|this is a sample question|sample question)/i.test(ask)) { ctx.note('question left out'); continue; }
    const t = (s) => words(String(s ?? '').trim(), ctx, ctx.home), why = q.explanations ?? {};
    out.push({ ask: t(ask), choices: keys.map((k) => ({ ok: k === hit, html: t(String(q.answers[k]).replace(/^\s*[a-d]\s*[.)]\s+/i, '')), why: /^\s*(explanation\b.*|)\s*$/i.test(why[k] ?? '') ? '' : t(why[k]) })) });
  }
  return out.length ? out : null;
}

// ---------- simulations ----------
const HOME = `${CDN}/content-library/interactive/v1/vlabs/`;
/** Addresses written inside the scripts: outside files come from our copy, and "/images/x.png" means the simulation's own folder. */
async function inside(text, ctx) {
  text = await swap(text, /(["'`])((?:https?:)?\/\/[^"'`\s<>\\${}]+\.(?:json|png|jpe?g|gif|svg|webp|glb|gltf|mp3|wav|ogg|hdr|obj|stl|mp4|css|js))(\?[^"'`]*)?\1/gi, async (m) => { if (DROP.test(m[2]) || BARRED.some(([r]) => r.test(m[2])) || /w3\.org|vlabs?\.(ac|co)\.in/.test(m[2])) return m[0]; const at = await lib(m[2] + (m[3] ?? '')); return at ? m[1] + HOME + at + m[1] : m[0]; });
  return text.replace(/(["'`(])\/((?:[\w@ .-]+\/)+[\w@ .-]+\.(?:png|jpe?g|gif|svg|webp|mp4|mp3|wav|json|glb|gltf|css|js|woff2?|ttf|csv))(?=["'`)?#])/gi, (all, q, p) => { const f = sameName(join(ctx.simDir, p)); return f ? q + relative(ctx.simDir, f).split('/').map(encodeURIComponent).join('/') : all; });
}
const tree = (d, skip = () => false) => listing(d).flatMap((n) => { const f = join(d, n); if (skip(n) || !existsSync(f)) return []; return statSync(f).isDirectory() ? tree(f, skip) : [f]; });
const MODULE_WEB = (ctx) => ({ name: 'web', setup(b) {
  const go = async (url) => { const got = await grab(url); if (!got) return { errors: [{ text: `outside part missing ${url}` }] }; return { path: got.at, pluginData: { url: got.url } }; };
  b.onResolve({ filter: /^https?:\/\// }, (a) => go(a.path));
  b.onResolve({ filter: /.*/ }, (a) => {
    if (a.kind === 'entry-point') return;
    const map = ctx.map ?? {};
    const key = Object.keys(map).filter((k) => k === a.path || (k.endsWith('/') && a.path.startsWith(k))).sort((x, y) => y.length - x.length)[0];
    if (key) { const to = map[key] + a.path.slice(key.length); return /^(https?:)?\/\//.test(to) ? go(to) : { path: resolve(ctx.mapDir, to) }; }
    if (a.pluginData?.url) return go(new URL(a.path, a.pluginData.url).href);
    if (/^\.{0,2}\//.test(a.path)) { const f = sameName(resolve(a.resolveDir, a.path.replace(/^\//, './').replace(/[?#].*$/, ''))); if (f) return { path: f }; }
  });
  b.onLoad({ filter: /\.(m?js)$|[^/]+$/ }, (a) => {
    if (a.pluginData?.url) return { contents: read(a.path).replace(/\bimport\.meta\.url\b/g, JSON.stringify(a.pluginData.url)), loader: 'js', pluginData: a.pluginData, resolveDir: dirname(a.path) };
    if (!/\.m?js$/.test(a.path)) return;
    return { contents: read(a.path).replace(/\bimport\.meta\.url\b/g, `new URL(${JSON.stringify(relative(ctx.pageDir, a.path) || '.')}, document.baseURI).href`), loader: 'js', resolveDir: dirname(a.path) };
  });
} });
async function bundle(entry, ctx, pageDir) {
  const r = await esbuild.build({ ...entry, bundle: true, write: false, absWorkingDir: pageDir, format: 'esm', target: 'es2022', logLevel: 'silent', legalComments: 'inline', loader: { '.json': 'json', '.css': 'empty', '.glsl': 'text', '.vert': 'text', '.frag': 'text' }, plugins: [MODULE_WEB(Object.assign(ctx, { pageDir }))] });
  // Vue tells a module from a component by this mark, which a bundle leaves out; minifying also drops the names of our folders
  const marked = r.outputFiles[0].text.replace(/(var __export = \(target, all\) => \{)/, '$1 Object.defineProperty(target, Symbol.toStringTag, { value: "Module" });');
  return (await esbuild.transform(marked, { minify: true, format: 'esm', target: 'es2022', legalComments: 'inline' })).code.replace(/<\/script/gi, '<\\/script').replace(/<!--/g, '<\\!--');
}
async function swap(text, re, fn) { const all = [...text.matchAll(re)], got = await Promise.all(all.map((m) => fn(m))); let out = '', at = 0; all.forEach((m, i) => { out += text.slice(at, m.index) + got[i]; at = m.index + m[0].length; }); return out + text.slice(at); }
async function simPage(file, ctx) {
  const dir = dirname(file), up = relative(dir, ctx.home) ? relative(dir, ctx.home) + '/' : '', toRoot = `${up}../../`;
  let s = read(file), old = false;
  const im = /<script[^>]*type\s*=\s*["']importmap["'][^>]*>([\s\S]*?)<\/script>/i.exec(s);
  ctx.map = null; if (im) { try { ctx.map = JSON.parse(im[1].replace(/,(\s*})/g, '$1')).imports; ctx.mapDir = dir; } catch { ctx.note('import map unreadable'); } s = s.replace(im[0], ''); }
  s = stay(s).replace(/<!--(?!\[if)[\s\S]*?-->/g, '').replace(/<base\b[^>]*>/gi, '').replace(/<meta[^>]+http-equiv\s*=\s*["']?(content-security-policy|refresh)[^>]*>/gi, '');
  s = s.replace(/<noscript>[\s\S]*?<\/noscript>/gi, (m) => (DROP.test(m) ? '' : m));
  const map = ctx.map;
  s = await swap(s, /<script\b([^>]*)>([\s\S]*?)<\/script\s*>/gi, async ([all, attrs, body]) => {
    const src = /\bsrc\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))/i.exec(attrs), url = (src?.[1] ?? src?.[2] ?? src?.[3] ?? '').trim();
    if (DROP.test(url) || (!url && /googletagmanager|google-analytics|gtag\('config'|disqus_shortname/.test(body) && body.length < 1500)) return '';
    const bar = BARRED.find(([r]) => r.test(url)); if (bar) return /^(CanvasJS|Highcharts|Google Charts)/.test(bar[1]) && ctx.charts && !ctx.drawn?.has(file) ? ((ctx.drawn ??= new Set()).add(file), `<script src="${toRoot}charts.js"></script>`) : '';
    const ctx2 = Object.assign(Object.create(ctx), { map, mapDir: dir });
    if (/type\s*=\s*["']?module/i.test(attrs)) {
      const entry = url ? (/^(https?:)?\/\//.test(url) ? { stdin: { contents: `import ${JSON.stringify(url.replace(/^\/\//, 'https://'))}`, resolveDir: dir } } : { entryPoints: [sameName(resolve(dir, url.replace(/^\//, './').replace(/[?#].*$/, ''))) ?? url] }) : { stdin: { contents: body, resolveDir: dir, loader: 'js' } };
      return `<script type="module">${await inside(await bundle(entry, ctx2, dir), ctx)}</script>`;
    }
    if (!url) return all.replace(body, '') === all ? all : all.slice(0, all.indexOf(body, all.indexOf('>'))) + (await inside(body, ctx)) + '</script>';
    const rest = attrs.replace(src[0], '').replace(/\b(integrity|crossorigin|referrerpolicy)(\s*=\s*("[^"]*"|'[^']*'|[^\s>]+))?/gi, '');
    if (/^(https?:)?\/\//.test(url)) {
      const at = await lib(url); if (!at) { ctx.note('outside script missing', url); return ''; }
      const shim = at.includes('/mathjax/'); if (shim) old = true;
      return `${shim ? '<script>VL.oldMathJax()</script>' : ''}<script${rest} src="${toRoot}${at}">${body}</script>`;
    }
    if (/mathjax/i.test(url)) { old = true; return `<script>VL.oldMathJax()</script><script src="${toRoot}_lib/mathjax/tex-mml-svg.js"></script>`; }
    return `<script${rest} src="${fix(url, dir, ctx)}">${body}</script>`;
  });
  s = await swap(s, /<link\b([^>]*)>/gi, async ([all, attrs]) => {
    const m = /\bhref\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))/i.exec(attrs), url = (m?.[1] ?? m?.[2] ?? m?.[3] ?? '').trim();
    if (url && /rel\s*=\s*["']?gettext/i.test(attrs)) return all;
    if (!url || !/\brel\s*=\s*["']?\s*stylesheet/i.test(attrs)) return '';
    if (BARRED.some(([r]) => r.test(url))) return '';
    if (!/^(https?:)?\/\//.test(url)) return `<link rel="stylesheet" href="${fix(url, dir, ctx)}">`;
    const at = await lib(url); if (!at) { ctx.note('outside style missing', url); return ''; }
    return `<link rel="stylesheet" href="${toRoot}${at}">`;
  });
  s = await swap(s, /(<style\b[^>]*>)([\s\S]*?)(<\/style>)/gi, async ([, a, b, c]) => a + (/(https?:)?\/\/|@font-face|@import/.test(b) ? await css(b, fromDisk(dir, ctx), ctx.note) : b) + c);
  s = await swap(s, /(<(?:img|audio|video|source|input)\b[^>]*?\bsrc\s*=\s*)(["'])([^"']+)\2/gi, async ([, a, q, u]) => { if (/^(https?:)?\/\//.test(u)) { const at = await lib(u); if (!at) ctx.note('outside picture missing', u); return a + q + (at ? toRoot + at : 'data:,') + q; } return a + q + fix(u, dir, ctx) + q; });
  const head = `<script>${ctx.pixels ? 'window.VL_PIXELS=1;' : ''}</script><script src="${toRoot}helper.js"></script>${(ctx.early ?? []).map((f) => `<script src="${relative(dir, f).split('/').map(encodeURIComponent).join('/')}.vl.js"></script>`).join('')}`;
  if (!/<meta[^>]+charset/i.test(s)) s = s.replace(/<head[^>]*>/i, (m) => m + '<meta charset="utf-8">');
  s = /<head[^>]*>/i.test(s) ? s.replace(/<head[^>]*>/i, (m) => m + LOCK + head) : /<html[^>]*>/i.test(s) ? s.replace(/<html[^>]*>/i, (m) => `${m}<head>${LOCK}${head}</head>`) : `<!doctype html><html><head><meta charset="utf-8">${LOCK}${head}</head>${s}`;
  if (!/<meta[^>]+viewport/i.test(s)) s = s.replace(LOCK, LOCK + '<meta name="viewport" content="width=device-width,initial-scale=1">');
  return s;
}
/** Same file, right capital letters: the published site forgives neither. */
function fix(url, dir, ctx) { if (/^(data:|blob:|#|javascript:|mailto:|[a-z]+:)/i.test(url) || /[{}$+]/.test(url)) return url; const cut = /^([^?#]*)(.*)$/.exec(url); let p = cut[1]; try { p = decodeURIComponent(p); } catch { /* as it is */ } if (p.startsWith('/')) p = '.' + p; const f = sameName(resolve(dir, p)); if (!f) return url; const r = relative(dir, f); return r === p || './' + r === p ? url : r.split('/').map(encodeURIComponent).join('/') + cut[2]; }
const fromDisk = (dir, ctx) => async (u) => { if (/^data:/.test(u)) return null; if (/^\/[^/]/.test(u) && ctx.simDir) { const f = sameName(join(ctx.simDir, u.replace(/[?#].*$/, ''))); if (f) return { bytes: readFileSync(f), from: fromDisk(dirname(f), ctx) }; } if (/^(https?:)?\/\//.test(u)) return fromWeb('https://x/')(u.startsWith('//') ? 'https:' + u : u); const f = sameName(resolve(dir, decodeURIComponent(u.replace(/[?#].*$/, '')))); return f && { bytes: readFileSync(f), from: fromDisk(dirname(f), ctx) }; };

// ---------- one experiment ----------
const USUAL = [['Aim', 'aim.md'], ['Theory', 'theory.md'], ['Pretest', 'pretest.json'], ['Procedure', 'procedure.md'], ['Simulation', 'simulation/index.html'], ['Posttest', 'posttest.json'], ['References', 'references.md']];
const NAMES = { Pretest: 'Check what you know', Posttest: 'Test yourself', Postest: 'Test yourself', 'Pre Test': 'Check what you know', 'Post Test': 'Test yourself' };
function steps(root, home) {
  const f = join(root, 'experiment-descriptor.json'); let d = null;
  if (isFile(f)) try { d = JSON.parse(read(f).replace(/,(\s*[\]}])/g, '$1')); } catch { /* use the usual order */ }
  if (!d) return USUAL.map(([label, file]) => ({ label, file: join(home, file), kind: label === 'Simulation' ? 'sim' : file.endsWith('.json') ? 'quiz' : 'text' }));
  const out = [], walk = (u, dir, group) => { for (const x of u.units ?? []) {
    if (x['unit-type'] === 'aim') out.push({ label: group ? `${group}: aim` : 'Aim', file: join(dir, 'aim.md'), kind: 'text', group });
    else if (x['unit-type'] === 'lu') walk(x, join(dir, x.basedir ?? '.'), String(x.label ?? '').trim());
    else if (x.source) { const t = x['content-type']; out.push({ label: String(x.label ?? '').trim(), file: join(dir, x.source), kind: t === 'simulation' ? 'sim' : /asses/.test(t) || x.source.endsWith('.json') ? 'quiz' : 'text', group }); }
  } };
  walk(d, join(home, d.basedir ?? '.'), '');
  return out;
}
/** The page a simulation really starts on: some first pages are only a link to it, some hold nothing or only a film. */
function opens(f, deep = 0) {
  const s = read(f).replace(/<!--[\s\S]*?-->/g, ''), body = s.replace(/[\s\S]*<\/head>/i, '').replace(/<(script|style)\b[\s\S]*?<\/\1\s*>/gi, ''), text = body.replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ').trim();
  const links = [...body.matchAll(/<a\b[^>]*href\s*=\s*["']([^"'#]+)["']/gi)].map((m) => m[1]), other = /<(iframe|canvas|button|input|video|svg|form|select|object|img)\b/i.test(body);
  if (links.length === 1 && text.length < 160 && deep < 2 && !/<(iframe|canvas|input|svg|form|select)\b/i.test(body)) { if (/^https?:/.test(links[0])) return null; const to = sameName(resolve(dirname(f), decodeURIComponent(links[0].replace(/[?#].*$/, '')))); if (to && /\.html?$/i.test(to)) return opens(to, deep + 1); }
  if (/<iframe[^>]+youtu/i.test(body) && !/<(button|input|canvas|select)\b/i.test(body) && text.length < 200) return null;
  if (!text && !other && !links.length) { const code = [...s.matchAll(/<script\b[^>]*src\s*=\s*["']([^"']+)["']/gi)].map((m) => sameName(resolve(dirname(f), m[1]))).filter(Boolean).reduce((n, x) => n + statSync(x).size, 0); if (code < 300 && s.length < 700) return null; }
  return f;
}
const EMPTY = /^(\s|#|link your|add your|references?:?|put your|theory|procedure|aim)*$/i;
async function experiment(row) {
  const root = join(SRC, row.repo), home = join(root, 'experiment'), name = row.repo.replace(/^exp-/, ''), out = join(OUT, name), notes = {};
  const ctx = { home, used: new Set(), later: [], note: (w, x) => { (notes[w] ??= []).push(x ?? 1); } };
  const lic = ['LICENSE', 'LICENSE.md', 'LICENSE.txt'].map((f) => join(root, f)).find(isFile);
  if (!lic || !/GNU AFFERO GENERAL PUBLIC LICENSE/.test(read(lic))) throw new Error('licence not confirmed');
  const list = steps(root, home), shown = [];
  for (const s of list) {
    const f = sameName(s.file); if (!f) { if (!/further|reference|assignment|contributor|feedback/i.test(s.label)) ctx.note('part missing', s.label); continue; }
    if (/feedback|contributor/i.test(s.label)) continue;
    const o = { title: NAMES[s.label] ?? s.label, kind: s.kind, group: s.group || undefined };
    if (s.kind === 'sim') { o.src = f; const to = opens(f); if (!to) { ctx.note('simulation is empty'); continue; } o.src = to; }
    else if (s.kind === 'quiz') { o.quiz = quiz(f, ctx); if (!o.quiz) continue; o.last = /post/i.test(s.label); }
    else { const raw = read(f); if (EMPTY.test(raw.replace(/<!--[\s\S]*?-->/g, ''))) continue; o.html = words(raw, ctx, dirname(f)); o.plain = clean(o.html, { allowedTags: [], allowedAttributes: {} }).replace(/\s+/g, ' ').trim(); if (!o.plain && !/<(img|iframe|video)/.test(o.html)) continue; }
    shown.push(o);
  }
  const sims = shown.filter((s) => s.kind === 'sim'); if (!sims.length) throw new Error('no simulation');
  rmSync(out, { recursive: true, force: true });
  let named = '';
  // which files the simulation may need: everything under its folder, plus pictures the texts show
  const skip = (n) => /^(node_modules|\.git|\.vscode|\.idea|venv|__pycache__|backend)$/i.test(n) || n.startsWith('.') || (/^(docs?|tests?)$/i.test(n) && !new RegExp(`["'(/]${n}/`).test(named));
  const simDirs = new Set(sims.map((s) => { const r = relative(home, s.src).split('/'); const i = r.findIndex((x) => /^simulations?$/i.test(x)); return join(home, ...r.slice(0, i < 0 ? -1 : i + 1)); }));
  named = sims.map((s) => read(s.src)).join('\n');
  const files = new Set([...simDirs].flatMap((d) => tree(d, skip)));
  // made in Flash: Ruffle, an open-source player, shows it; the film's own page only asks for a plug-in nobody has any more
  const films = sims.filter((s) => { const t = read(s.src).replace(/<!--[\s\S]*?-->/g, ''); const found = [...t.matchAll(/["'=](?:https?:\/\/[^"']*\/)?((?:\.{0,2}\/)?[\w .%/&()-]+\.swf)/gi)].map((m) => m[1]).map((u) => sameName(resolve(dirname(s.src), decodeURIComponent(u)))).find(Boolean) ?? (/flash player/i.test(t) ? sameName(join(dirname(s.src), 'flash/simulation/index.swf')) : null); if (!found) return false; s.film = found; s.vars = /flashvars\s*[=:]\s*["']([^"']*=[^"']*)["']/i.exec(t)?.[1]; return true; });
  if (films.length) for (const f of tree(join(home, 'Common'), (n) => /^highcharts$/i.test(n))) files.add(f);
  const codes = [...files].filter((f) => /\.(m?js|html?)$/i.test(f) && statSync(f).size < 4e6), code = codes.map(read).join('\n');
  const paid = (f) => /\.(js|css)$/i.test(f) && BARRED.find(([r]) => r.test(relative(home, f)) || (/\.js$/i.test(f) && statSync(f).size > 1000 && statSync(f).size < 4e6 && /^\s*\/[*\/]/.test(read(f).slice(0, 50)) && r.test(read(f).slice(0, 500))));
  if (/\.swf\b|flash player/i.test(sims.filter((s) => !s.film).map((s) => read(s.src).replace(/<!--[\s\S]*?-->/g, '')).join(''))) throw new Error('needs Flash');
  if (/<applet|application\/x-java/i.test(sims.map((s) => read(s.src)).join(''))) throw new Error('needs Java');
  const bare = (t) => t.replace(/<!--[\s\S]*?-->|\/\*[\s\S]*?\*\//g, '').replace(/^\s*\/\/.*$/gm, ''), tags = /<(?:script|link)\b[^>]*(?:src|href)[^>]*>/gi;
  const own = codes.filter((f) => !/jquery|bootstrap/i.test(f.split('/').pop()) && !paid(f)).map((f) => (/\.html?$/i.test(f) ? bare(read(f)).replace(tags, '') : bare(read(f)))).join('\n'), loads = codes.flatMap((f) => bare(read(f)).match(tags) ?? []).join('');
  for (const [loaded, name, used] of BARRED) if (loaded.test(loads) && used.test(own)) { if (/^(CanvasJS|Highcharts|Google Charts)/.test(name)) ctx.charts = true; else throw new Error(`needs ${name}`); }
  if (/svc[-a-z]*\.vlabs\.ac\.in/.test(own)) throw new Error('needs their server');
  ctx.pixels = /getImageData|toDataURL|TextureLoader|loadImage\(|loadSound\(|crossOrigin|GLTFLoader|BABYLON|PIXI|createImageBitmap|CubeTexture/.test(own);
  const data = ctx.pixels || [...files].some((f) => f.endsWith('.po')) || /\bfetch\(|XMLHttpRequest|\$\.(get|getJSON|ajax|post)\(|\.load\(|loadJSON|loadTable|loadStrings|d3\.(json|csv|tsv|xml|text)|axios/.test(own);
  ctx.simDir = dirname(sims[0].src);
  // some scripts insist on having their data at once; that only works when it has arrived before them
  if (data && (/open\([^)]*,\s*(false|!1)\s*\)|async\s*:\s*(false|!1)/.test(own) || [...files].some((f) => f.endsWith('.po')))) { let n = 0; ctx.early = [...files].filter((f) => /\.(json|csv|txt|xml|po)$/i.test(f) && !/package(-lock)?\.json|(hi|ml|tl|te|ta|mr|kn|bn)-IN/.test(f) && statSync(f).size < 4e5).filter((f) => (n += statSync(f).size) < 3e6).slice(0, 40); }
  for (const f of ctx.used) files.add(f);
  let size = 0;
  for (const f of [...files]) for (const m of /\.(html?|js)$/i.test(f) && codes.includes(f) ? read(f).matchAll(/["'(]((?:\.\.\/)+[^"'()\s]+\.(?:png|jpe?g|gif|svg|mp4|mp3|css|js))["')]/gi) : []) { const g = sameName(resolve(dirname(f), m[1])) ?? sameName(resolve([...simDirs][0], m[1])); if (g && g.startsWith(home)) files.add(g); }
  for (const f of files) {
    const ext = extname(f).toLowerCase(); if ((JUNK.has(ext) && !ctx.used.has(f) && !(films.length && ext === '.swf')) || paid(f)) continue;
    const to = join(out, 'e', relative(home, f)), n = statSync(f).size; mkdirSync(dirname(to), { recursive: true });
    if (/\.html?$/.test(ext) && n < 4e6) writeFileSync(to, await simPage(f, ctx).catch((e) => { if (sims.some((s) => s.src === f) || /^needs/.test(e.message)) throw e; ctx.note('side page left out', e.message.slice(0, 80)); return ''; }));
    else if (ext === '.css') { const t = read(f).replace(/url\(\s*(["']?)\/(?!\/)([^"')]+)\1\s*\)/g, (all, q, u) => { const g = sameName(join(ctx.simDir, u.replace(/[?#].*$/, ''))); return g ? `url("${relative(dirname(f), g).split('/').map(encodeURIComponent).join('/')}")` : all; }); writeFileSync(to, /(https?:)?\/\/|@font-face|@import/.test(t) ? await css(t, fromDisk(dirname(f), ctx), ctx.note) : t); }
    else if (ext === '.js') { const t = stay(read(f)).replace(/\/\/[#@] sourceMappingURL=.*/g, ''); writeFileSync(to, n < 4e6 ? await inside(t, ctx) : t); }
    else copyFileSync(f, to);
    size += statSync(to).size;
    if (n < 45e6 && ((films.length && (ext === '.swf' || DATA.has(ext) || MEDIA.has(ext))) || (data && (DATA.has(ext) || (ext === '.html' && /\.load\(/.test(own)))) || (ctx.pixels && MEDIA.has(ext) && n < 12e6))) writeFileSync(to + '.vl.js', `VL.put("${readFileSync(to).toString('base64')}")`);
  }
  for (const f of ['css/common-styles.css', 'css/common-styles-responsive.css', 'js/instruction-box.js', 'js/iframeResize.js']) if (code.includes(`assets/${f}`) && !existsSync(join(out, 'e/assets', f))) { mkdirSync(dirname(join(out, 'e/assets', f)), { recursive: true }); copyFileSync(join(SHARED, f), join(out, 'e/assets', f)); }
  for (const s of films) {
    const name = s.film.split('/').pop(), here = dirname(join(out, 'e', relative(home, s.film))), root = `${relative(here, OUT)}/`;
    mkdirSync(here, { recursive: true });
    writeFileSync(join(here, 'vl-play.html'), `<!doctype html><html lang="en"><head><meta charset="utf-8">${LOCK}<meta name="viewport" content="width=device-width,initial-scale=1"><title>Simulation</title><script src="${root}helper.js"></script><style>html,body{margin:0;height:100%;background:#fff}#film,ruffle-player{display:block;width:100%;height:100%}</style></head><body><div id="film"></div>
<script>window.RufflePlayer={config:{publicPath:"${root}_lib/ruffle/",autoplay:"on",unmuteOverlay:"hidden",letterbox:"on",contextMenu:"off",backgroundColor:"#FFFFFF",allowScriptAccess:false,logLevel:"error"}}</script><script src="${root}_lib/ruffle/ruffle.js"></script>
<script>var p=window.RufflePlayer.newest().createPlayer();document.getElementById("film").append(p);p.ruffle().load({url:${JSON.stringify(encodeURIComponent(name))},parameters:${JSON.stringify((s.vars ?? '').replace(/&amp;/g, '&'))}})</script></body></html>`);
    s.src = join(home, relative(join(out, 'e'), here), 'vl-play.html'); delete s.film; delete s.vars;
  }
  for (const s of sims) { s.src = 'e/' + relative(home, s.src).split('/').map(encodeURIComponent).join('/'); }
  const swapOut = async (h) => swap(h, /\u0003([^\u0003]+)\u0003/g, async ([, u]) => { const at = await lib(u.replace(/&amp;/g, '&')); if (!at) ctx.note('outside picture missing', u); return at ? `../${at}` : 'data:,'; });
  for (const s of shown) { if (s.html) s.html = await swapOut(s.html); for (const q of s.quiz ?? []) { q.ask = await swapOut(q.ask); for (const c of q.choices) { c.html = await swapOut(c.html); c.why = await swapOut(c.why); } } }
  const source = `https://github.com/virtual-labs/${row.repo}`;
  const aim = shown.find((s) => s.title === 'Aim')?.plain ?? shown.find((s) => s.kind === 'text')?.plain ?? '';
  const page = { steps: shown.map(({ plain, ...s }) => s) };
  writeFileSync(join(out, 'index.html'), `<!doctype html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><meta name="robots" content="noindex">${LOCK}<title>${esc(row.title)}</title><link rel="stylesheet" href="../player.css"></head>
<body><header><select id="step" class="grow" aria-label="Steps"></select><span class="grow big"></span><button id="guide" class="btn" type="button" aria-pressed="false" hidden>Show steps</button><button id="fit" class="btn" type="button" aria-pressed="true" hidden>Fit</button><button id="full" class="btn" type="button">Full screen</button><button id="go" class="btn main" type="button">Open simulation</button></header>
<main><nav id="steps" aria-label="Steps"></nav><article id="text" tabindex="-1"></article><section id="stage" hidden></section><aside id="side" hidden aria-label="Steps to follow"></aside></main>
<div id="move"><button id="back" class="btn" type="button">Back</button><span id="at" class="hint"></span><button id="next" class="btn main" type="button">Next</button></div>
<footer><span>Experiment by <a href="${esc(row.labUrl)}" target="_blank" rel="noopener">Virtual Labs, ${esc(row.lab)}</a>, Ministry of Education, Government of India. <a href="https://www.gnu.org/licenses/agpl-3.0.html" target="_blank" rel="noopener">AGPL 3.0</a>: <a href="${source}" target="_blank" rel="noopener">original source</a>, <a href="https://github.com/Vacademy-io/vacademy_edtech_platform/tree/main/interactive_library" target="_blank" rel="noopener">our changes</a>. No warranty.</span></footer>
<script>window.LAB=${JSON.stringify(page).replace(/</g, '\\u003c')}</script><script src="../player.js"></script></body></html>`);
  return { name, repo: row.repo, title: row.title, aim: aim.slice(0, 700), sims: sims.map((s) => s.src), steps: shown.length, quiz: shown.filter((s) => s.quiz).reduce((n, s) => n + s.quiz.length, 0), youtube: !!ctx.youtube, flash: films.length > 0, mb: Math.round(size / 1e5) / 10, notes };
}

mkdirSync(OUT, { recursive: true });
mkdirSync(join(OUT, '_lib/mathjax'), { recursive: true });
for (const f of tree(MJ)) if (/tex-mml-svg\.js$|input\/tex\/extensions/.test(f)) { const to = join(OUT, '_lib/mathjax', relative(MJ, f)); mkdirSync(dirname(to), { recursive: true }); copyFileSync(f, to); }
writeFileSync(join(OUT, 'helper.js'), read('src/vlab-helper.js')); writeFileSync(join(OUT, 'player.js'), read('src/vlab.js')); writeFileSync(join(OUT, 'charts.js'), read('src/vlab-charts.js')); writeFileSync(join(OUT, 'player.css'), read('src/style.css') + read('src/projects.css') + read('src/vlab.css'));
const RUFFLE = `${process.env.NODE_PATH.split(':')[0]}/@ruffle-rs/ruffle`;
mkdirSync(join(OUT, '_lib/ruffle'), { recursive: true });
for (const f of listing(RUFFLE)) if (/\.(js|wasm)$|LICENSE/.test(f)) { const to = join(OUT, '_lib/ruffle', f); if (f.endsWith('.js')) writeFileSync(to, read(join(RUFFLE, f)).replace(/\/\/# sourceMappingURL=.*/, '')); else if (f.endsWith('.wasm')) writeFileSync(to + '.vl.js', `VL.put("${readFileSync(join(RUFFLE, f)).toString('base64')}")`); else copyFileSync(join(RUFFLE, f), to); }
const rows = JSON.parse(read(LIST)), items = [], left = [];
let at = 0; await Promise.all(Array.from({ length: 6 }, async () => { while (at < rows.length) { const row = rows[at++]; try { items.push(await experiment(row)); } catch (e) { left.push([row.repo, e.message.split('\n')[0].slice(0, 160)]); rmSync(join(OUT, row.repo.replace(/^exp-/, '')), { recursive: true, force: true }); } if ((items.length + left.length) % 200 === 0) console.log(items.length, 'built', left.length, 'left out'); dirs.clear(); } }));
const count = (l) => Object.entries(l.reduce((m, x) => ((m[x] = (m[x] ?? 0) + 1), m), {})).sort((a, b) => b[1] - a[1]);
items.sort((a, b) => a.name.localeCompare(b.name)); if (ITEMS) writeFileSync(ITEMS, JSON.stringify({ items, left }, null, 1));
console.log(items.length, 'built,', Math.round(items.reduce((n, i) => n + i.mb, 0)), 'MB; questions', items.reduce((n, i) => n + i.quiz, 0)); console.log('left out', left.length, count(left.map((l) => l[1])).slice(0, 40)); console.log('notes', count(items.flatMap((i) => Object.keys(i.notes))));
process.exit(0);
