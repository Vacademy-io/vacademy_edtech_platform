/**
 * Builds the robot arm pages from a copy of https://github.com/ndahn/Rocksi (MIT) with its npm packages installed (--ignore-scripts):
 * python3 tools/shrink_arm_models.py <rocksi/assets/models> <small> <mesh files>, then node tools/build_arm.mjs <rocksi> <small> <out> <items.json>
 */
import { cp, mkdir, readFile, readdir, rm, writeFile } from 'node:fs/promises';
import { existsSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { build } from 'esbuild';
import { ARM_TASKS } from '../src/arm-tasks.mjs';
const [, , R, SMALL, OUT, LIST] = process.argv, must = (s, a, b) => { if (!s.includes(a)) throw new Error(`not found any more: ${a}`); return s.replace(a, b); };
await rm(OUT, { recursive: true, force: true }); await mkdir(`${OUT}/tasks`, { recursive: true });
const put = async (to, data) => { await mkdir(dirname(join(OUT, to)), { recursive: true }); await writeFile(join(OUT, to), data); };
const pack = async (to, from) => put(`${to}.vl.js`, `VL.put("${await readFile(from, 'base64')}")`);

const SHIM = {
  path: `const join = (...a) => { const root = (/^\\w+:\\/\\/[^/]+/.exec(a[0]) || [''])[0], o = []; a[0] = a[0].slice(root.length); a.join('/').split('/').forEach((p) => { if (p === '..') o.pop(); else if (p && p !== '.') o.push(p); }); return (root ? root + '/' : '') + o.join('/'); }; module.exports = { join };`,
  alert: 'export const popInfo = () => {}, popSuccess = popInfo, popWarning = popInfo, popError = popInfo, msgBoxInfo = () => ({ show() {} });',
  gui: 'export const initGui = () => {};',
  helpers: `export const getDesiredRobot = () => window.TASK.robot, getDesiredLanguage = () => 'en', isTouch = () => matchMedia('(hover: none)').matches, canHover = () => matchMedia('(hover: hover)').matches, isNarrowScreen = () => innerWidth < 820, localize = (k) => k;`,
};
const MESH = `
import { BufferAttribute, BufferGeometry, Group, Mesh, MeshPhongMaterial, Color, DoubleSide } from 'three';
export function mesh(path, manager, done) { // small files made by tools/shrink_arm_models.py
  manager.itemStart(path);
  fetch(path + '.bin').then((r) => r.arrayBuffer()).then((b) => {
    const h = new DataView(b).getUint32(0, true), parts = JSON.parse(new TextDecoder().decode(new Uint8Array(b, 4, h))), g = new Group(); let at = 4 + h; const take = (T, n) => { const a = new T(b, at, n), s = a.byteLength; at += s + (-s & 3); return a; };
    for (const p of parts) {
      const q = take(Uint16Array, p.n * 3), n = take(Int8Array, p.n * 3), t = take(Uint32Array, p.t * 3), v = new Float32Array(p.n * 3); for (let i = 0; i < v.length; i++) v[i] = q[i] * p.grid + p.lo[i % 3];
      const geo = new BufferGeometry(); geo.setAttribute('position', new BufferAttribute(v, 3)); geo.setAttribute('normal', new BufferAttribute(n, 3, true)); geo.setIndex(new BufferAttribute(t, 1));
      const c = p.colour || [.35, .37, .4, 1]; g.add(new Mesh(geo, new MeshPhongMaterial({ color: new Color(c[0], c[1], c[2]), opacity: c[3], transparent: c[3] < 1, side: DoubleSide, shininess: 20 })));
    }
    done(g); manager.itemEnd(path);
  }).catch((e) => { done(null, e); manager.itemError(path); manager.itemEnd(path); });
}`;
const scene = (c) => {
  for (const r of ['franka', 'niryo', 'sawyer']) c = must(c, `require('./robots/${r}')`, `require('./robots/${r}').default`);
  c = must(c, "$('.robot-info').on('click', evt => popInfo(robot.info.DE))", ''); c = must(c, "$('.loading-lightbox').hide();", 'window.ARM_LOADED = true; if (window.onArmLoaded) window.onArmLoaded();');
  c = must(c, 'urdfLoader.packages = robot.packages;', 'urdfLoader.packages = robot.packages; urdfLoader.loadMeshCb = mesh;'); c = must(c, 'camera.position.set(8, 20, 17);', 'camera.position.set(12, 12.5, 9.5);');
  c = must(c, 'camera.lookAt(0, 0, 10);', ''); c = must(c, 'cameraControl.damping = 0.2;', 'cameraControl.damping = 0.2; cameraControl.target.set(2.5, 0, 2); cameraControl.update();');
  c = must(c, 'renderer.setPixelRatio(window.devicePixelRatio)', 'renderer.setPixelRatio(Math.min(2, window.devicePixelRatio))'); c = must(c, 'new WebGLRenderer()', 'new WebGLRenderer({ antialias: true })');
  return `import { mesh } from 'arm-mesh';\n${c}`;
};
const rocksi = { name: 'rocksi', setup(b) {
  b.onResolve({ filter: /^rocksi\// }, (a) => ({ path: join(R, 'src', a.path.slice(7) + (a.path.endsWith('.js') ? '' : '.js')) }));
  b.onResolve({ filter: /^(three|blockly|js-interpreter)(\/|$)/ }, (a) => (a.importer.startsWith(R) || a.pluginData ? null : b.resolve(a.path, { resolveDir: R, kind: a.kind, pluginData: 1 })));
  b.onResolve({ filter: /^path$/ }, () => ({ path: 'path', namespace: 'shim' })); b.onResolve({ filter: /^arm-mesh$/ }, () => ({ path: 'mesh', namespace: 'shim' }));
  b.onResolve({ filter: /\/(alert|gui|helpers)$/ }, (a) => (a.importer.startsWith(join(R, 'src')) && !/blocks/.test(a.path) ? { path: a.path.split('/').pop(), namespace: 'shim' } : null));
  b.onLoad({ filter: /.*/, namespace: 'shim' }, (a) => ({ contents: a.path === 'mesh' ? MESH : SHIM[a.path], resolveDir: R }));
  b.onLoad({ filter: /simulator\/robots\/\w+\.js$/ }, async (a) => ({ contents: (await readFile(a.path, 'utf8')).replace('module.exports =', 'export default').replace("import NiryoGenerator from '../../editor/generators/niryo_v3'", 'const NiryoGenerator = null') }));
  b.onLoad({ filter: /simulator\/scene\.js$/ }, async (a) => ({ contents: scene(await readFile(a.path, 'utf8')) }));
  b.onLoad({ filter: /objects\/createObjects\.js$/ }, async (a) => ({ contents: must(await readFile(a.path, 'utf8'), 'export function setTCSimObjectsOnClick(raycaster) {', 'export function setTCSimObjectsOnClick(raycaster) {\n    if (!window.TASK.free) return false;') }));
} };
await build({ entryPoints: ['src/arm.js'], bundle: true, minify: true, format: 'iife', outfile: `${OUT}/engine/arm.js`, plugins: [rocksi], nodePaths: [join(R, 'node_modules')], define: { 'process.env.PUBLIC_URL': 'ARM_ROOT', 'process.env.NODE_ENV': '"production"', global: 'window' }, logLevel: 'error', legalComments: 'external' });
await put('engine/arm.css', await readFile('src/arm.css')); await put('engine/helper.js', await readFile('src/vlab-helper.js'));
await cp(join(R, 'node_modules/blockly/media'), `${OUT}/media`, { recursive: true });

// ---- the arms: the description files as they are, the meshes made small, and each maker's licence
const M = join(R, 'assets/models'), seen = new Set();
const PACK = { franka: ['franka_description'], niryo: ['niryo_robot_description'], sawyer: ['sawyer_description', 'robotiq_2f_85_gripper_visualization', 'robotiq_3f_gripper_visualization'] };
const walk = async (d) => (await readdir(d, { withFileTypes: true, recursive: true })).filter((f) => f.isFile()).map((f) => join(f.parentPath || f.path, f.name));
for (const d of Object.values(PACK).flat()) {
  for (const f of await walk(join(M, d))) { const to = f.slice(M.length + 1); if (/\.(xacro|yaml)$/.test(f)) await pack(`models/${to}`, f); else if (/licen[sc]e|notice/i.test(f.split('/').pop())) { await put(`models/${to.replace(/(\.\w+)?$/, '')}.txt`, await readFile(f)); seen.add(d); } }
  if (existsSync(join(SMALL, d))) for (const f of await walk(join(SMALL, d))) await pack(`models/${f.slice(SMALL.length + 1)}`, f);
}
console.log('licence files for', [...seen].join(', ')); await cp(join(R, 'LICENSE'), `${OUT}/LICENSE.txt`);

const MADE = { franka: 'Franka Emika (Apache 2.0)', niryo: 'Niryo (GPL 3.0)', sawyer: 'Rethink Robotics (Apache 2.0), gripper by Robotiq (BSD)' };
const items = [];
for (const { solution, topic, ...t } of ARM_TASKS) { await put(`tasks/${t.id}.js`, `window.TASK=${JSON.stringify(t)};window.MADE=${JSON.stringify(MADE[t.robot])};`); items.push({ id: t.id, topic, title: t.title, goal: t.goal, robot: t.robot, solution }); }
await put('index.html', `<!DOCTYPE html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Robot arm</title><link rel="stylesheet" href="engine/arm.css"></head>
<body data-tab="arm"><div id="starting" role="status">Getting the arm ready…</div>
<section id="lesson"><div class="what"><h1 id="title"></h1><p id="goal"></p><p class="hint" id="tip"></p></div><div class="do"><button id="help" aria-expanded="false" aria-controls="tip">Hint</button><button id="again">Start again</button><button id="go">▶ Run</button></div></section>
<div id="tabs" role="tablist"><button id="tabBlocks" role="tab">Blocks</button><button id="tabArm" role="tab">Arm</button></div>
<main><div id="blocks"></div><div class="sim-container"><div id="sim-canvas"></div><div id="hand"><span id="where"></span><button id="handBtn" aria-expanded="false" aria-controls="more">Move by hand</button><div id="more"><div id="joints"></div><button id="gOpen">Open the gripper</button> <button id="gClose">Close the gripper</button></div></div></div></main>
<div id="answer" role="alertdialog" aria-labelledby="answerTitle" hidden><h2 id="answerTitle"></h2><p id="answerText"></p><button id="answerOk">OK</button></div>
<footer id="credit">Simulator: <a href="https://github.com/ndahn/Rocksi" target="_blank" rel="noopener">Rocksi</a> by Nikolas Dahn and Lukas Greipel (MIT). Arm model: <span id="made"></span>. <a href="https://github.com/Vacademy-io/vacademy_edtech_platform/tree/main/interactive_library" target="_blank" rel="noopener">Our changes</a></footer>
<script src="engine/helper.js"></script><script>
var ARM_ROOT = location.href.replace(/[^/]*([?#].*)?$/, '');
var id = (/[?&]task=([\\w-]+)/.exec(location.search) || [0, 'arm-lift'])[1];
function add(s, next) { var e = document.createElement('script'); e.src = s; e.onload = next; e.onerror = function () { document.getElementById('starting').textContent = 'This page could not load. Check the connection and try again.'; }; document.body.appendChild(e); }
add('tasks/' + id + '.js', function () { document.getElementById('made').textContent = window.MADE; add('engine/arm.js'); });
</script></body></html>`);
await writeFile(LIST, JSON.stringify(items, null, 1)); console.log(items.length, 'arm activities');
