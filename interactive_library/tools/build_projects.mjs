/**
 * Turns Raspberry Pi Foundation coding projects (github.com/raspberrypilearning, CC BY-SA 4.0) into lesson pages.
 *   NODE_PATH=<node_modules> node tools/build_projects.mjs <projects folder> <shared parts folder> <pick list> <items.json>
 * Needs markdown-it 14, highlight.js 11, js-yaml 4, scratchblocks 3.6 (MIT). Writes dist/projects/<name>/ and the list of items.
 */
import { createRequire } from 'node:module';
import { createHash } from 'node:crypto';
import { cpSync, existsSync, mkdirSync, readFileSync, readdirSync, rmSync, statSync, writeFileSync } from 'node:fs';
const require = createRequire(`${process.env.NODE_PATH}/`);
const MarkdownIt = require('markdown-it'), hljs = require('highlight.js'), yaml = require('js-yaml');
const [projects, parts, pick, itemsFile] = process.argv.slice(2);
const OUT = 'dist/projects', LANGS = { en: 'en', 'hi-IN': 'hi', 'mr-IN': 'mr', 'te-IN': 'te', 'kn-IN': 'kn' };
const SKIP = new Set(['brain-game hi']); // its blocks were translated by hand into words Scratch does not know
const warn = {}, note = (what, where) => (warn[what] ??= new Set()).add(where);
const esc = (s) => String(s).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
const read = (f) => readFileSync(f, 'utf8').replace(/\r/g, '').replace(/^﻿/, '');

const code = (text, lang = '') => {
  const l = lang.toLowerCase().replace('python3', 'python');
  // Small slips in the originals that the block drawing does not forgive.
  if (l.startsWith('blocks')) text = text.replace(/^[ \t]*\+[ \t]+/gm, '+').replace(/(::\s*\w+)\s*\+(?=\s*([>)\]]|$))/gm, '$1').replace(/\s*::\s*\+(?=\s*[>)\]])/g, '').replace(/\{/g, '<').replace(/\}/g, '>');
  if (l.startsWith('blocks')) return `<pre class="blocks">${esc(text.trimEnd())}</pre>\n`;
  const body = hljs.getLanguage(l) ? hljs.highlight(text.trimEnd(), { language: l }).value : esc(text.trimEnd());
  return `<pre class="code"><code>${body}</code></pre>\n`;
};
const md = new MarkdownIt({ html: true, linkify: false });
md.disable('code'); // these pages indent text freely and never mean code by it
md.renderer.rules.fence = (t, i) => code(t[i].content, t[i].info.trim().split(/\s+/)[0]);
// Text inside an HTML block is still meant as markdown here.
md.renderer.rules.html_block = (t, i) => (/<(svg|style|script)/.test(t[i].content) ? t[i].content : md.renderInline(t[i].content)) + '\n';

/** "--- task ---" and friends become HTML; the settings between two "---" lines after a marker are read as YAML. */
function markers(text, ctx) {
  const lines = text.replace(/[ \t]*---[ \t]*(\/?)(task|hints?|collapse|challenge|save|no-print|print-only|code)[ \t]*---[ \t]*/g, '\n--- $1$2 ---\n').split('\n'), out = [];
  let skip = 0, hint = 0, fence = null; // the indent of the open code block; some originals forget to close one
  for (let i = 0; i < lines.length; i++) {
    const m = /^\s*---\s*(\/?)([a-z-]+)\s*---\s*$/.exec(lines[i]);
    const f = /^(\s*)```(.*)$/.exec(lines[i]);
    if (f && !skip) {
      if (fence !== null) out.push(`${fence}\`\`\``);
      if (fence === null || f[2].trim()) { fence = f[1]; out.push(lines[i]); } else fence = null;
      continue;
    }
    if (m && fence !== null) { out.push(`${fence}\`\`\``); fence = null; }
    if (!m) { if (!skip) out.push(lines[i]); continue; }
    const [, end, name] = m;
    let set = {};
    const settings = () => {
      let j = i + 1;
      while (j < lines.length && !lines[j].trim()) j++;
      if (lines[j]?.trim() !== '---') return;
      let k = j + 1;
      while (k < lines.length && lines[k].trim() !== '---') k++;
      try { set = yaml.load(lines.slice(j + 1, k).join('\n')) ?? {}; } catch { const t = /title:\s*(.+)/.exec(lines.slice(j, k).join('\n')); set = { title: t?.[1] }; }
      i = k;
    };
    if (name === 'print-only') { skip += end ? -1 : 1; continue; }
    if (skip) continue;
    const put = (html) => out.push('', html, '');
    if (name === 'code' && !end) {
      settings();
      const body = [];
      for (i++; i < lines.length && !/^\s*---\s*\/code\s*---/.test(lines[i]); i++) body.push(lines[i]);
      const s = body.join('\n').replace(/^\n+/, '');
      put(`\`\`\`\`\`${set.language ?? ''}\n${s}\n\`\`\`\`\``);
    } else if (name === 'task') put(end ? '</div></div>' : '<div class="task"><button type="button" class="tick" aria-pressed="false" aria-label="Done"></button><div>');
    else if (name === 'collapse') { if (!end) settings(); put(end ? '</div></details>' : `<details><summary>${esc(set.title ?? ctx.words.more)}</summary><div>`); }
    else if (name === 'hints') { hint = 0; }
    else if (name === 'hint') put(end ? '</div></details>' : `<details class="hint-box"><summary>${ctx.words.hint} ${++hint}</summary><div>`);
    else if (name === 'challenge') put(end ? '</div>' : '<div class="challenge">');
    else if (name === 'save') put(`<p class="save">${ctx.words.save}</p>`);
    else if (name !== 'no-print' && name !== 'code') note(`marker ${name}`, ctx.name);
  }
  return out.join('\n');
}

const WORDS = {
  en: { more: 'More', hint: 'Hint', save: 'Save your project.', steps: 'Steps', next: 'Next', back: 'Back', check: 'Check my answer', right: 'Correct!', wrong: 'Not yet. Try again.', of: 'of', quiz: 'You got {n} of {m} right.', see: 'See it working', watch: 'Watch the video', open: 'Open' },
  hi: { more: 'और जानें', hint: 'संकेत', save: 'अपना प्रोजेक्ट सेव करें।', steps: 'चरण', next: 'आगे', back: 'पीछे', check: 'मेरा उत्तर जाँचें', right: 'सही!', wrong: 'अभी नहीं। फिर से कोशिश करें।', of: '/', quiz: '{m} में से {n} सही।', see: 'इसे चलते हुए देखें', watch: 'वीडियो देखें', open: 'खोलें' },
  mr: { more: 'अधिक', hint: 'सूचना', save: 'तुमचा प्रोजेक्ट सेव्ह करा.', steps: 'पायऱ्या', next: 'पुढे', back: 'मागे', check: 'माझे उत्तर तपासा', right: 'बरोबर!', wrong: 'अजून नाही. पुन्हा प्रयत्न करा.', of: '/', quiz: '{m} पैकी {n} बरोबर.', see: 'हे चालू पहा', watch: 'व्हिडिओ पहा', open: 'उघडा' },
  te: { more: 'మరిన్ని', hint: 'సూచన', save: 'మీ ప్రాజెక్ట్‌ను సేవ్ చేయండి.', steps: 'దశలు', next: 'తర్వాత', back: 'వెనుకకు', check: 'నా సమాధానం సరిచూడు', right: 'సరైనది!', wrong: 'ఇంకా కాదు. మళ్ళీ ప్రయత్నించండి.', of: '/', quiz: '{m} లో {n} సరైనవి.', see: 'ఇది పనిచేయడం చూడండి', watch: 'వీడియో చూడండి', open: 'తెరవండి' },
  kn: { more: 'ಇನ್ನಷ್ಟು', hint: 'ಸುಳಿವು', save: 'ನಿಮ್ಮ ಪ್ರಾಜೆಕ್ಟ್ ಉಳಿಸಿ.', steps: 'ಹಂತಗಳು', next: 'ಮುಂದೆ', back: 'ಹಿಂದೆ', check: 'ನನ್ನ ಉತ್ತರ ಪರಿಶೀಲಿಸಿ', right: 'ಸರಿ!', wrong: 'ಇನ್ನೂ ಇಲ್ಲ. ಮತ್ತೆ ಪ್ರಯತ್ನಿಸಿ.', of: '/', quiz: '{m} ರಲ್ಲಿ {n} ಸರಿ.', see: 'ಇದು ಕೆಲಸ ಮಾಡುವುದನ್ನು ನೋಡಿ', watch: 'ವೀಡಿಯೊ ನೋಡಿ', open: 'ತೆರೆಯಿರಿ' },
};

/** Copies a picture next to the page (the project's own language first, then English) and gives its new address. */
function picture(src, from, ctx) {
  const file = decodeURIComponent(src.split(/[?#]/)[0]).replace(/^\.?\//, '');
  for (const dir of from) {
    const path = `${dir}/${file}`;
    if (!existsSync(path) || !statSync(path).isFile()) continue;
    const same = createHash('md5').update(readFileSync(path)).digest('hex');
    if (ctx.pictures[same]) return ctx.pictures[same];
    const name = ctx.pictures[same] = path.replace(`${projects}/`, '').replace(`${parts}/`, '').replace(`${ctx.name}/`, '').replace(/[^A-Za-z0-9.]+/g, '-').toLowerCase();
    if (!/\.(png|gif|jpe?g|svg|webp|mp4|webm)$/.test(name)) { note(`file type ${name.split('.').pop()}`, ctx.name); delete ctx.pictures[same]; return null; }
    cpSync(path, `${OUT}/${ctx.name}/${name}`);
    return name;
  }
  return null;
}

function tidy(html, from, ctx) {
  const link = (href, text) => `<p><a class="go" href="${esc(href)}" target="_blank" rel="noopener">${text} ↗</a></p>`;
  html = html.replace(/<script[\s\S]*?<\/script>/gi, '').replace(/<style[\s\S]*?<\/style>/gi, '').replace(/\son[a-z]+\s*=\s*("[^"]*"|'[^']*')/gi, '');
  html = html.replace(/<iframe\b[^>]*?src\s*=\s*["']([^"']+)["'][^>]*>[\s\S]*?(<\/iframe>|$)/gi, (_, src) => {
    src = src.replace(/&amp;/g, '&');
    const s = /scratch\.mit\.edu\/projects\/(?:embed\/)?(\d+)/.exec(src), y = /youtube(?:-nocookie)?\.com\/embed\/([\w-]+)/.exec(src);
    if (s) return link(`https://scratch.mit.edu/projects/${s[1]}/`, ctx.words.see);
    if (y) return link(`https://www.youtube.com/watch?v=${y[1]}`, ctx.words.watch);
    return /^https:/.test(src) ? link(src, ctx.words.see) : '';
  });
  // {:class="x"} and {:width="300px"} belong to what stands before them.
  html = html.replace(/(<code)>((?:(?!<\/code>)[\s\S])*)<\/code>\s?\{:\s*class=(?:&quot;|"|'|“)([\w -]+)(?:&quot;|"|'|”)[^}]*\}/g, '$1 class="$3">$2</code>');
  html = html.replace(/(<img[^>]*?)\s*\/?>\s*\{:([^}]*)\}/g, (_, img, a) => { const w = /width=(?:&quot;|"|')?(\d+)/.exec(a); return `${img}${w ? ` width="${w[1]}"` : ''}>`; });
  html = html.replace(/\{:[^}<\n]{0,120}\}?/g, '').replace(/\*\*([^*<>\n]{1,120})\*\*/g, '<strong>$1</strong>');
  html = html.replace(/<(img|video|source)\b([^>]*?)\ssrc\s*=\s*["']([^"']+)["']([^>]*)>/gi, (_, tag, a, src, b) => {
    if (/^data:image/.test(src)) return _;
    const own = /^https?:/.test(src) ? null : picture(src, from, ctx);
    if (!own) { note('picture left out', `${ctx.name}: ${src.slice(0, 90)}`); return ''; }
    return `<${tag}${a} src="${own}"${tag === 'img' ? ' loading="lazy"' : ''}${b}>`;
  });
  html = html.replace(/<a\b([^>]*?)href="([^"]*)"([^>]*)>/gi, (all, a, href) => {
    if (a.includes('class="go"')) return all;
    if (href.startsWith('#')) return '<a>';
    const to = /^https?:/.test(href) ? href : /^(resources|solutions|images)\//.test(href) ? `https://projects.raspberrypi.org/en/projects/${ctx.name}` : href.startsWith('/') ? `https://projects.raspberrypi.org${href}` : null;
    if (!to) { note('link left out', `${ctx.name}: ${href}`); return '<a>'; }
    return `<a href="${to}" target="_blank" rel="noopener">`;
  });
  return html.replace(/<br\s*\/?>\s*(?=<\/p>)/g, '').replace(/<p>\s*<\/p>/g, '');
}

function page(text, from, ctx, depth = 0) {
  text = text.replace(/<!--[\s\S]*?-->/g, '');
  // [[[name]]] is a help text shared between projects.
  const held = [];
  text = text.replace(/^[ \t]*\[\[\[\s*([\w-]+)\s*\]\]\][ \t]*$/gm, (_, part) => {
    const dir = [`${parts}/${part}/${ctx.dir}`, `${parts}/${part}/en`].find((d) => existsSync(`${d}/step_1.md`));
    if (!dir || depth > 2) { note('help text left out', `${ctx.name}: ${part}`); return ''; }
    const meta = yaml.load(read(`${dir}/meta.yml`), { json: true });
    held.push(`<details><summary>${esc(meta.title)}</summary><div>${page(read(`${dir}/step_1.md`), [dir, `${parts}/${part}/en`], ctx, depth + 1)}</div></details>`);
    return `\n<!--held-${depth}-${held.length - 1}-->\n`;
  });
  text = text.replace(/^((?:>\s*)*)\[!(\w+)\]\s*$/gm, (_, q, kind) => `${q}**${kind[0] + kind.slice(1).toLowerCase()}**\n${q}`);
  let html = tidy(md.render(markers(text, ctx)), from, ctx);
  return html.replace(new RegExp(`<!--held-${depth}-(\\d+)-->`, 'g'), (_, n) => held[n]);
}

function quiz(dir, from, ctx) {
  const files = readdirSync(dir).filter((f) => /^question_\d+\.md$/.test(f)).sort((a, b) => parseInt(a.slice(9)) - parseInt(b.slice(9)));
  const out = files.map((f) => {
    const all = read(`${dir}/${f}`), body = /---\s*question\s*---([\s\S]*?)---\s*choices\s*---([\s\S]*?)---\s*\/choices\s*---/.exec(all);
    if (!body) return null;
    const ask = page(body[1].replace(/^\s*---\n[\s\S]*?\n---\n/, ''), from, ctx);
    const choices = body[2].split(/^\s*- (?=\([ x]\))/m).slice(1).map((c) => {
      const why = /---\s*feedback\s*---([\s\S]*?)---\s*\/feedback\s*---/.exec(c);
      return { ok: c[1].toLowerCase() === 'x', html: page(c.slice(3).replace(/---\s*feedback[\s\S]*/, '').trim(), from, ctx), why: why ? page(why[1].trim(), from, ctx) : '' };
    });
    return choices.filter((c) => c.ok).length === 1 ? { ask, choices } : null;
  });
  if (out.includes(null) || !out.length) { note('quiz left out', `${ctx.name} ${ctx.dir}`); return null; }
  return out;
}

const css = read('src/style.css') + read('src/projects.css'), items = [];
rmSync(OUT, { recursive: true, force: true });
for (const row of read(pick).trim().split('\n')) {
  const [topic, names] = row.split('|');
  for (const name of names.trim().split(/\s+/)) {
    mkdirSync(`${OUT}/${name}`, { recursive: true });
    if (!/by-sa/i.test(readdirSync(`${projects}/${name}`).filter((f) => /^licen[cs]e/i.test(f)).map((f) => read(`${projects}/${name}/${f}`)).join())) throw new Error(`${name}: licence not confirmed`);
    const en = yaml.load(read(`${projects}/${name}/en/meta.yml`), { json: true }), talks = {}, pictures = {};
    for (const [dir, lang] of Object.entries(LANGS)) {
      if (SKIP.has(`${name} ${lang}`)) continue;
      const at = `${projects}/${name}/${dir}`, home = `${projects}/${name}/en`;
      if (!existsSync(`${at}/meta.yml`)) continue;
      const meta = yaml.load(read(`${at}/meta.yml`), { json: true });
      // An older translation may have other steps than the English page has now; it is fine as long as it is whole.
      const steps = meta.steps ?? [];
      if (!steps.length || !steps.every((_, i) => existsSync(`${at}/step_${i + 1}.md`))) { note('translation incomplete', `${name} ${lang} ${steps.length}`); continue; }
      if (lang !== 'en' && steps.length !== en.steps.length) note('translation has its own steps', `${name} ${lang} ${steps.length}/${en.steps.length}`);
      if (lang !== 'en') { // a file that is still mostly English is not a translation
        const t = steps.map((_, i) => read(`${at}/step_${i + 1}.md`)).join(' ');
        const own = (t.match(/[ऀ-ॿఀ-೿]/g) ?? []).length, latin = (t.match(/[A-Za-z]/g) ?? []).length;
        if (own < latin * 0.35) { note('translation mostly English', `${name} ${lang}`); continue; }
      }
      const ctx = { name, dir, pictures, words: WORDS[lang] };
      talks[lang] = { title: String(meta.title).trim(), steps: steps.map((s, i) => {
        const path = s.knowledge_quiz?.path ?? (typeof s.knowledge_quiz === 'string' ? s.knowledge_quiz : null);
        const q = path ? [`${at}/${path}`, `${home}/${path}`].filter(existsSync)[0] : null;
        return { title: String(s.title).trim(), html: page(read(`${at}/step_${i + 1}.md`), [at, home], ctx), quiz: q ? quiz(q, [q, at, home], ctx) : null };
      }) };
    }
    const tool = topic.startsWith('Scratch') ? ['Scratch', 'https://scratch.mit.edu/projects/editor/'] : topic.startsWith('Without') ? null : ['Code Editor', 'https://editor.raspberrypi.org/en'];
    const text = JSON.stringify({ name, tool, talks, words: WORDS }).replace(/</g, '\\u003c');
    const title = String(en.title).trim();
    writeFileSync(`${OUT}/${name}/index.html`, `<!doctype html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><meta name="robots" content="noindex"><title>${esc(title)}</title><style>${css}</style></head>
<body><header><select id="step" class="grow" aria-label="Steps"></select><select id="lang" aria-label="Language"></select><a id="tool" class="btn" target="_blank" rel="noopener"></a></header>
<main><nav id="steps" aria-label="Steps"></nav><article id="text" tabindex="-1"></article></main>
<div id="move"><button id="back" class="btn" type="button"></button><span id="at" class="hint"></span><button id="next" class="btn main" type="button"></button></div>
<footer><span>From <a href="https://projects.raspberrypi.org/en/projects/${name}" target="_blank" rel="noopener">${esc(title)}</a> by the Raspberry Pi Foundation, <a href="https://creativecommons.org/licenses/by-sa/4.0/" target="_blank" rel="noopener">CC BY-SA 4.0</a>. Layout changed for this lesson.</span></footer>
<script>window.PROJECT=${text}</script><script src="../blocks.js"></script><script src="../player.js"></script></body></html>`);
    items.push({ name, topic, title, description: String(en.description ?? '').replace(/\s+/g, ' ').trim(), langs: Object.keys(talks), steps: en.steps.length, quiz: talks.en.steps.some((s) => s.quiz) });
  }
}
const sb = `${process.env.NODE_PATH}/scratchblocks`;
const hindi = read(`${sb}/locales/hi.json`);
writeFileSync(`${OUT}/blocks.js`, `${read(`${sb}/build/scratchblocks.min.js`).replace(/\/\/# sourceMappingURL.*/, '')}\nscratchblocks.loadLanguages({hi:${hindi}});`);
writeFileSync(`${OUT}/player.js`, read('src/projects.js'));
writeFileSync(itemsFile, JSON.stringify(items, null, 1));
console.log(items.length, 'projects;', ['hi', 'mr', 'te', 'kn'].map((l) => `${l} ${items.filter((i) => i.langs.includes(l)).length}`).join(', '), '; with a quiz', items.filter((i) => i.quiz).length);
for (const [what, where] of Object.entries(warn)) console.log(`- ${what}: ${where.size}`, [...where].slice(0, 12).join(' | '));
