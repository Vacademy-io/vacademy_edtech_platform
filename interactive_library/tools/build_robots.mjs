/**
 * Builds the robot pages from a copy of https://github.com/QuirkyCort/gears (GPL 3.0): node tools/build_robots.mjs <gears/public> <out> <items.json>
 * One engine for all; robots/index.html?task=<id> loads tasks/<id>.js. Data files get a "<file>.vl.js" beside them (see src/vlab-helper.js).
 */
import { cp, mkdir, readdir, readFile, rm, stat, writeFile } from 'node:fs/promises';
import { dirname, join } from 'node:path';
import { TASKS } from '../src/robot-tasks.mjs';
const [, , G, OUT, LIST] = process.argv, CDN = 'https://d1om4dxj9e7kkd.cloudfront.net';
const text = (f) => readFile(join(G, f), 'utf8'), must = (s, a, b) => { if (!s.includes(a)) throw new Error(`not found any more: ${a}`); return s.replace(a, b); };
await rm(OUT, { recursive: true, force: true }); await mkdir(`${OUT}/tasks`, { recursive: true });
const put = async (to, data) => { await mkdir(dirname(join(OUT, to)), { recursive: true }); await writeFile(join(OUT, to), data); };
const packed = new Set(), pack = async (to, from = join(G, to)) => { if (packed.has(to)) return; packed.add(to); await put(`${to}.vl.js`, `VL.put("${await readFile(from, 'base64')}")`); };

// ---- the engine
const page = await text('index.html'), srcs = [...page.replace(/<!--[\s\S]*?-->/g, '').matchAll(/<script src="([^"?]+)/g)].map((m) => m[1]).filter((s) => !/world_(Missions|Configurator|Paintball)/.test(s));
const own = (s) => s.startsWith('js/') || s.startsWith('blockly_plugins'); // ours to change; the rest are libraries kept as they are
let libs = '', app = '', after = '';
for (const s of srcs) {
  let code = await text(s);
  if (s.startsWith('ace-')) continue;
  if (s.endsWith('World_Base.js')) code = must(code, "'<p>Gears cannot load this image.</p>'", "'<p>The floor could not be loaded.</p>'");
  if (s.endsWith('js/blockly.js')) code = must(code, "self.loadXmlText(localStorage.getItem('blocklyXML'))", 'self.loadXmlText(window.TASK.blocks || null)');
  if (s.endsWith('js/babylon.js')) code = must(must(code, 'this.world = worlds[0];', 'this.world = worlds.find((w) => w.name == window.TASK.world);'), 'self.world.setOptions().then', 'self.world.setOptions(window.TASK.options).then');
  if (s.endsWith('js/simPanel.js')) code = code.replace('self.showFPS = false;', 'self.showFPS = false; self.worldOptionsSetting = window.TASK.options;');
  if (s.endsWith('js/main.js')) code = must(must(code, 'self.showWhatsNew();', ''), "window.addEventListener('beforeunload', self.checkUnsaved);", '');
  if (s.startsWith('js/worlds/world_Grid')) { app += challenges(await text('js/worlds/extra/challenges_basic.js')) + '\n;\n'; }
  if (s.endsWith('js/robotTemplates.js')) code += `\n;robotTemplates.push(Object.assign(JSON.parse(JSON.stringify(robotTemplates[0])), { name: 'twBasic', bodyEdgeToWheelCenterZ: 7, casterDiameter: 4 }));\nrobotTemplates[robotTemplates.length - 1].components.forEach((c) => { if (c.type == 'GPSSensor') c.position = [0, 2.5, 1]; if (c.type == 'GyroSensor') c.position = [0, 2.5, -2]; });`;
  if (s.endsWith('js/Robot.js')) code += `\n;var robots = []; var robot = new Robot(); robot.options = Object.assign({}, robotTemplates.find((r) => r.name == window.TASK.robot)); robot.player = 'single'; robots.push(robot);`;
  if (s.includes('field-multilineinput')) code += '\n;registerFieldMultilineInput();';
  code = code.replace(/\n\/\/# sourceMappingURL=.*/g, '');
  if (own(s)) app += `${code}\n;\n`; else if (/^blockly-/.test(s)) after += `${code}\n;\n`; else libs += `${code}\n;\n`;
}
/** The built-in challenges: their settings come with the task, their robot is ours, and nobody has to copy a code. */
function challenges(code) {
  code = must(code, 'return fetch(options.jsonFile)\n      .then(response => response.json())\n      .then(function(data){', 'return Promise.resolve({ options: {} }).then(function(data){');
  code = code.replaceAll("'<p>Completion code: ' + completionCode + '</p>' +", '').replaceAll('Click the "Reset" button then try again!', 'Press "Start again" and change your program.').replaceAll("You didn\\'t make it this time, but don\\'t give up!", 'The robot did not end in the green box. Change your program and run it again.').replaceAll("'<p>You missed ' + remaining + ' boxes.</p>'", "'<p>Still to visit: ' + remaining + '.</p>'").replaceAll('https://files.aposteriori.com.sg/get/ygcmWx4oSE.json', '');
  return must(must(code, 'if (self.options.useDefaultRobot)', 'if (false)'), "if (robot.options.name != 'twBasic')", 'if (false)');
}
await put('engine/libs.js', libs); await put('engine/blockly.js', after);
// the order matters: msg.js and widgets.js come before Blockly, nothing in them needs it
await put('engine/gears.js', app);
const font = await readFile(join(G, 'fonts/icomoon.woff'), 'base64');
const css = (await text('css/main.css')).replace(/@font-face\s*{[\s\S]*?}/, `@font-face{font-family:"icomoon";src:url(data:font/woff;base64,${font}) format("woff")}`) + (await text('css/widgets.css'));
if (/url\((?!["']?data:)/.test(css)) console.warn('css still points at', css.match(/url\((?!["']?data:)[^)]*\)/g));
await put('engine/robots.css', `${css}\n${await readFile('src/robots.css', 'utf8')}`);
await put('engine/helper.js', `window.VL_PIXELS=1;\n${await readFile('src/vlab-helper.js', 'utf8')}`);
await put('engine/lesson.js', await readFile('src/robots.js', 'utf8'));
for (const f of ['ace.js', 'ext-language_tools.js', 'mode-python.js', 'theme-monokai.js', 'snippets/python.js', 'snippets/text.js', 'ext-searchbox.js']) await stat(join(G, 'ace-1.11.2', f)).then(() => cp(join(G, 'ace-1.11.2', f), join(OUT, 'ace-1.11.2', f)), () => {});
await cp(join(G, 'blockly-9.0.0/media'), `${OUT}/blockly-9.0.0/media`, { recursive: true }); await mkdir(`${OUT}/blockly-9.0.0/msg/js`, { recursive: true }); await cp(join(G, 'blockly-9.0.0/msg/js/en.js'), `${OUT}/blockly-9.0.0/msg/js/en.js`);
await cp(join(G, 'audio/fanfare.mp3'), `${OUT}/audio/fanfare.mp3`, { recursive: true });
await cp(join(G, 'LICENSE').replace('/public', ''), `${OUT}/LICENSE.txt`);
for (const f of ['toolbox.xml', 'customBlocks.json', ...['click', 'delete', 'disconnect'].map((m) => `blockly-9.0.0/media/${m}.mp3`), 'js/simPython.js', 'python/nn.py', 'python/json.js', 'ammo/ammo-20210414.wasm.wasm', 'ev3dev2/motor.py', 'ev3dev2/sound.py', 'ev3dev2/button.py', 'ev3dev2/sensor/__init__.py', 'ev3dev2/sensor/lego.py', 'ev3dev2/sensor/virtual.py', 'ev3dev2/Training_Wheels.py', ...['parameters', 'tools', 'hubs', 'ev3devices', 'robotics'].map((m) => `pybricks/${m}.py`)]) await pack(f);
for (const d of ['textures/robot', 'textures/box', 'textures/cylinder', 'textures/sphere', 'textures/maps/Line Following', 'textures/maps/Gyro', 'textures/maps/Sumo', 'textures/maps/Fire Rescue', 'textures/maps/Arena', 'textures/maps']) for (const f of await readdir(join(G, d))) if (/\.(png|jpg)$/.test(f)) await pack(`${d}/${f}`);
for (const f of await readdir('assets/robot-floors')) await pack(`floors/${f}`, `assets/robot-floors/${f}`);

// ---- the tasks
const FLOOR = { n7NJNWounP: 'floors/stone.jpg', KJpuubu9CA: 'floors/cracked.jpg', ssWV4C2EZp: 'floors/water.png', '6f9tFT9tXt': 'floors/grid.png', GF87PWvKUb: 'floors/cell.png' };
const items = [];
for (const t of TASKS) {
  const { file, topic, ...task } = t;
  if (file) {
    const raw = (await text(`worlds/challenges_basic/${file}.json`)).replace(/https:\/\/files\.aposteriori\.com\.sg\/get\/(\w+)\.\w+/g, (_, id) => { if (!FLOOR[id]) throw new Error(`no floor for ${id}`); return FLOOR[id]; });
    if (raw.includes('http')) throw new Error(`${file} still points outside`);
    task.options = { ...JSON.parse(raw).options, jsonFile: `worlds/challenges_basic/${file}.json` };
    for (const m of new Set([...raw.matchAll(/"(models\/[^"]+)"/g)].map((x) => x[1]))) await pack(m);
  } else if (t.world === 'challenges_basic') task.options = { jsonFile: `own/${t.id}`, ...t.options };
  await put(`tasks/${t.id}.js`, `window.TASK=${JSON.stringify(task)}`);
  items.push({ id: t.id, topic, title: t.title, goal: t.goal, own: !file });
}
const LOCK = `default-src ${CDN} 'unsafe-inline' 'unsafe-eval' data: blob:`;
await put('index.html', `<!doctype html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><meta name="robots" content="noindex">
<meta http-equiv="Content-Security-Policy" content="${LOCK}"><title>Robot</title>
<script src="engine/helper.js"></script><script>document.write('<script src="tasks/' + (/[?&]task=([a-z0-9-]+)/.exec(location.search) || [0, 'basic-1'])[1] + '.js"><\\/script>')</script>
<link rel="stylesheet" href="engine/robots.css"></head>
<body><div id="starting">Getting the robot ready…</div>
<div id="lesson"><div class="what"><h1 id="title"></h1><p id="goal"></p><p id="tip" class="hint"></p></div><div class="do"><button id="go" type="button">▶ Run</button><button id="again" type="button">Start again</button><button id="help" type="button" aria-expanded="false">Hint</button></div></div>
${page.slice(page.indexOf('<header>'), page.indexOf('</main>') + 7)}
<div id="credit">Simulator: <a href="https://github.com/QuirkyCort/gears" target="_blank" rel="noopener">Gears</a> by A Posteriori, <a href="LICENSE.txt" target="_blank" rel="noopener">GPL 3.0</a>, <a href="https://github.com/Vacademy-io/vacademy_edtech_platform/tree/main/interactive_library" target="_blank" rel="noopener">adapted by us</a>. 3D scenery: Kay Lousberg, Quaternius, Kenney (CC0). Crates: Texasfunk101 (CC BY 3.0).</div>
<script src="engine/libs.js"></script><script src="ace-1.11.2/ace.js"></script><script src="ace-1.11.2/ext-language_tools.js"></script><script src="engine/blockly.js"></script><script src="engine/gears.js"></script>
<script>blockly.init()</script><script src="engine/lesson.js"></script></body></html>`);
await writeFile(LIST, JSON.stringify(items, null, 1));
console.log(items.length, 'tasks,', packed.size, 'data files');
