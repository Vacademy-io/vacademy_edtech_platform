/**
 * Builds the micro:bit pages: node tools/build_microbit.mjs <simulator> <gears/public> <images.json> <out> <items.json>
 * <simulator> holds build/{simulator.js,firmware.js,firmware.wasm} and LICENSE of github.com/microbit-foundation/micropython-microbit-v2-simulator (MIT, v0.2.0); the editor is Ace (BSD) from the copy in Gears.
 */
import { cp, mkdir, readFile, rm, writeFile } from 'node:fs/promises';
import { MB_TASKS } from '../src/microbit-tasks.mjs';
const [, , S, G, IMAGES, OUT, LIST] = process.argv;
await rm(OUT, { recursive: true, force: true }); for (const d of ['tasks', 'build', 'engine', 'ace']) await mkdir(`${OUT}/${d}`, { recursive: true });
await cp(`${S}/build/simulator.js`, `${OUT}/build/simulator.js`); await cp(`${S}/build/firmware.js`, `${OUT}/build/firmware.js`); await cp(`${S}/LICENSE`, `${OUT}/LICENSE.txt`);
await writeFile(`${OUT}/build/firmware.wasm.vl.js`, `VL.put("${await readFile(`${S}/build/firmware.wasm`, 'base64')}")`);
for (const f of ['ace.js', 'mode-python.js']) await cp(`${G}/ace-1.11.2/${f}`, `${OUT}/ace/${f}`);
await writeFile(`${OUT}/engine/helper.js`, await readFile('src/vlab-helper.js')); await writeFile(`${OUT}/engine/microbit.css`, await readFile('src/microbit.css'));
await writeFile(`${OUT}/engine/microbit.js`, `window.MB_IMAGES=${JSON.stringify(JSON.parse(await readFile(IMAGES, 'utf8')))};\n${await readFile('src/microbit.js', 'utf8')}`);
const items = [];
for (const { solution, play, topic, ...t } of MB_TASKS) { await writeFile(`${OUT}/tasks/${t.id}.js`, `window.TASK=${JSON.stringify(t)};`); items.push({ id: t.id, topic, title: t.title, goal: t.goal, solution, play }); }
await writeFile(`${OUT}/index.html`, `<!DOCTYPE html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>micro:bit</title><link rel="stylesheet" href="engine/microbit.css"></head>
<body data-tab="code"><div id="starting" role="status">Getting the board ready…</div>
<section id="lesson"><div class="what"><h1 id="title"></h1><p id="goal"></p><p class="hint" id="tip"></p></div><div class="do"><button id="help" aria-expanded="false" aria-controls="tip">Hint</button><button id="again">Start again</button><button id="go">▶ Run</button></div></section>
<div id="tabs" role="tablist"><button id="tabCode" role="tab">Program</button><button id="tabBoard" role="tab">Board</button></div>
<main><div id="left"><div id="code"></div></div><div id="right"><div id="board"></div><div class="play-button-container"><button class="play-button"></button></div><p id="note" role="status"></p><ul id="steps"></ul><div id="world"></div><pre id="out" hidden aria-label="Printed text"></pre></div></main>
<footer id="credit">Board simulator: <a href="https://github.com/microbit-foundation/micropython-microbit-v2-simulator" target="_blank" rel="noopener">Micro:bit Educational Foundation and Damien P. George</a> (MIT). Editor: Ace (BSD).</footer>
<script src="engine/helper.js"></script><script src="ace/ace.js"></script><script>
var id = (/[?&]task=([\\w-]+)/.exec(location.search) || [0, 'mb-heart'])[1];
function add(s, next) { var e = document.createElement('script'); e.src = s; e.onload = next; e.onerror = function () { document.getElementById('starting').textContent = 'This page could not load. Check the connection and try again.'; }; document.body.appendChild(e); }
add('tasks/' + id + '.js', function () { add('engine/microbit.js'); });
</script></body></html>`);
await writeFile(LIST, JSON.stringify(items, null, 1)); console.log(items.length, 'micro:bit activities');
