/**
 * Robot arm pages. The arm, its movement and its blocks come from Rocksi (github.com/ndahn/Rocksi, MIT); this file replaces its page:
 * the task on top, blocks on the left, the arm on the right, sliders to move by hand, checks, and the message to the lesson.
 */
import { BlocklyCustomEN } from 'rocksi/i18n/blockly_en';
import 'rocksi/editor/constants/colors';
import 'rocksi/editor/constants/params';
import 'rocksi/editor/blocks/helpers';
import 'rocksi/editor/blocks/movement';
import 'rocksi/editor/blocks/objects';
import 'rocksi/editor/blocks/extras';
import 'rocksi/editor/generators/javascript';
import { addSimObject, remSimObjects, randomColour, remControledSimObject, getSimObjects, getSimObject, isAttached } from 'rocksi/simulator/objects/createObjects';
import Simulation from 'rocksi/simulator/simulation';
import { addRenderCallback, disablePointerEvents, enablePointerEvents, getScene } from 'rocksi/simulator/scene';
import { CanvasTexture, CylinderGeometry, Mesh, MeshBasicMaterial, MeshPhongMaterial, SphereGeometry, Sprite, SpriteMaterial, Vector3 } from 'three';
const Interpreter = require('js-interpreter'), Blockly = require('blockly'); // required, not imported: the blocks add to this very object

const T = window.TASK, $id = (i) => document.getElementById(i), JS = Blockly.JavaScript;
Blockly.setLocale(BlocklyCustomEN);
Object.assign(Blockly.Msg, {
  ROCKSI_CATEGORY_MOVE: 'Move', ROCKSI_CATEGORY_OBJECTS: 'Gripper', ROCKSI_CATEGORY_LOGIC: 'Loops', ROCKSI_CATEGORY_EXTRAS: 'More',
  ROCKSI_BLOCK_MOVE: 'Move to %1', ROCKSI_BLOCK_DEFAULTPOSE: 'start position', ROCKSI_BLOCK_JOINTABSOLUTE: 'Turn %1 to %2', ROCKSI_BLOCK_JOINTRELATIVE: 'Turn %1 by %2',
  ROCKSI_BLOCK_GRIPPEROPEN: 'Open the gripper', ROCKSI_BLOCK_GRIPPERCLOSE: 'Close the gripper', ROCKSI_BLOCK_HOLDING: 'is holding something', ROCKSI_BLOCK_SETSPEED_MOVE: 'the arm', ROCKSI_BLOCK_SETSPEED_GRIPPER: 'the gripper',
  ROCKSI_BLOCK_TASKSPACEPOSE_TOOLTIP: 'A place: x is forward, y is to the side, z is up. The arrow on the block copies where the arm is now.',
});
// a place is x, y and z; the three angles stay in the block but out of sight
const place = Blockly.Blocks.task_space_pose, init = place.init;
place.init = function () { init.call(this); this.inputList.forEach((i) => i.fieldRow.forEach((f) => { if (/ROLL|PITCH|YAW/.test(f.name || '') || /[ϕθψ]/.test(f.getText())) f.setVisible(false); })); };
JS.joint_space_pose = (b) => { const p = []; for (let i = 1; i < 8; i++) { const v = b.getFieldValue('JOINT_' + i); if (v !== null && v !== undefined) p.push(v); } return ['[' + p + ']', JS.ORDER_ATOMIC]; };
JS.is_attached = () => ['holding()', JS.ORDER_FUNCTION_CALL];
const shapes = Blockly.Blocks.add_sim_object, json = shapes.init;
shapes.init = function () { const own = this.jsonInit; this.jsonInit = function (j) { j.args0[0].options = j.args0[0].options.filter((o) => !/shaft|custom/.test(o[1])); own.call(this, j); }; json.call(this); };

// ---- blocks as XML
const field = (n, v) => `<field name="${n}">${v}</field>`, at = (x, y, z, lock = '') => `<block type="task_space_pose" ${lock}>${field('X', x)}${field('Y', y)}${field('Z', z)}</block>`;
const LOCK = 'editable="false" deletable="false" movable="false"';
const thing = (o) => [`add_sim_object" id="${o.id}" ${LOCK} x="10`, `${field('OBJECT_SHAPE', o.shape)}<value name="COLOUR"><block type="colour_picker" ${LOCK}>${field('COLOUR', o.colour)}</block></value><value name="SCALE"><block type="scale" ${LOCK}>${field('NUM', 1)}</block></value><value name="POSE">${at(o.x, o.y, 0, LOCK)}</value>`];
const step = (s) => ({
  to: () => ['move', `<value name="POSE">${at(s[1], s[2], s[3])}</value>`], home: () => ['move', '<value name="POSE"><block type="default_pose"/></value>'], open: () => ['gripper_open', ''], close: () => ['gripper_close', ''], wait: () => ['wait', field('SECONDS', s[1])],
  joint: () => ['joint_absolute', field('JOINT', s[1]) + field('DEGREES', s[2])], turn: () => ['joint_relative', field('JOINT', s[1]) + field('DEGREES', s[2])],
  repeat: () => ['controls_repeat', `${field('TIMES', s[1])}<statement name="DO">${chain(s[2].map(step))}</statement>`],
}[s[0]]());
const chain = (l) => l.reduceRight((next, [type, inside]) => `<block type="${type}">${inside}${next ? `<next>${next}</next>` : ''}</block>`, '');
const program = (steps) => `<xml>${chain([...(T.objects || []).map(thing), ...steps.map(step)])}</xml>`;
const demo = { id: 'cube1', colour: '#e53935', x: 5, y: 0, shape: 'cube' };
const starter = () => T.free ? `<xml>${chain([[`add_sim_object" x="10`, thing(demo)[1].replaceAll(LOCK, '')], ...[['open'], ['to', 5, 0, 2], ['to', 5, 0, .2], ['close'], ['to', 5, 0, 3]].map(step)])}</xml>` : program(T.start || []);
const cat = (n, s, b) => `<category name="%{BKY_ROCKSI_CATEGORY_${n}}" colour="${s}">${b}</category>`, plain = (...t) => t.map((x) => `<block type="${x}"/>`).join('');
const TOOLS = '<xml>' + cat('MOVE', '#4c97ff', (T.only === 'joints' ? '' : `<block type="move"><value name="POSE">${at(5, 0, 2)}</value></block>${chain([step(['home'])])}${plain('joint_space_pose')}`) + plain('joint_absolute', 'joint_relative'))
  + (T.only === 'joints' ? '' : cat('OBJECTS', '#59c059', plain('gripper_open', 'gripper_close') + (T.free ? `<block type="add_sim_object">${thing({ ...demo, y: 2 })[1].replaceAll(LOCK, '')}</block>` + plain('colour_picker', 'colour_random') : '')))
  + cat('LOGIC', '#ff9f29', `<block type="controls_repeat">${field('TIMES', 4)}</block>` + (T.only === 'joints' ? '' : `<block type="controls_if"><value name="IF0"><block type="is_attached"/></value></block><block type="controls_whileUntil"/>` + plain('is_attached', 'logic_negate', 'logic_boolean')) + plain('controls_flow_statements'))
  + cat('EXTRAS', '#ff6680', plain('wait', 'set_speed', 'comment')) + '</xml>';

// ---- the page
$id('title').textContent = document.title = T.title; $id('goal').textContent = T.goal;
if (T.hint) { $id('tip').textContent = 'Hint: ' + T.hint; $id('help').onclick = function () { this.setAttribute('aria-expanded', $id('lesson').classList.toggle('open')); fit(); }; } else $id('help').remove();
let sim, workspace, interpreter, running = false, turnNo = 0, done = false;
const fit = () => { window.dispatchEvent(new Event('resize')); if (workspace) Blockly.svgResize(workspace); };
const tab = (n) => { document.body.dataset.tab = n; $id('tabBlocks').setAttribute('aria-selected', n === 'blocks'); $id('tabArm').setAttribute('aria-selected', n === 'arm'); fit(); };
$id('tabBlocks').onclick = () => tab('blocks'); $id('tabArm').onclick = () => tab('arm');
const say = (good, title, text) => { $id('answer').className = good ? 'good' : ''; $id('answerTitle').textContent = title; $id('answerText').textContent = text; $id('answer').hidden = false; $id('answerOk').focus(); };
$id('answerOk').onclick = () => { $id('answer').hidden = true; };
const setGo = (on) => { running = on; $id('go').textContent = on ? '■ Stop' : '▶ Run'; $id('go').classList.toggle('on', on); document.querySelectorAll('#hand input, #hand button').forEach((e) => { e.disabled = on; }); };

// ---- balls, discs and what has been reached
const balls = [], tip = new Vector3(); let next = 0, swings = 0, side = 0;
function label(text) { const c = document.createElement('canvas'); c.width = c.height = 64; const g = c.getContext('2d'); g.fillStyle = '#1f2937'; g.font = 'bold 48px sans-serif'; g.textAlign = 'center'; g.textBaseline = 'middle'; g.fillText(text, 32, 34); const s = new Sprite(new SpriteMaterial({ map: new CanvasTexture(c), depthTest: false })); s.scale.set(.6, .6, 1); return s; }
function scenery() {
  (T.balls || []).forEach((p, i) => { const b = new Mesh(new SphereGeometry(.45, 24, 16), new MeshPhongMaterial({ color: 0xf9c80e, transparent: true, opacity: .75 })); b.position.set(...p); if (T.balls.length > 1) { const l = label(i + 1); l.renderOrder = 9; b.add(l); } getScene().add(b); balls.push(b); });
  (T.discs || []).forEach(([, x, y, c]) => { const d = new Mesh(new CylinderGeometry(.55, .55, .02, 40), new MeshBasicMaterial({ color: c })); d.rotation.x = Math.PI / 2; d.position.set(x, y, .01); getScene().add(d); });
}
const fresh = () => { next = swings = side = 0; balls.forEach((b) => b.material.color.set(0xf9c80e)); };
function watch(robot) {
  robot.tcp.object.getWorldPosition(tip); $id('where').textContent = `Tip of the arm: x ${tip.x.toFixed(1)}  y ${tip.y.toFixed(1)}  z ${tip.z.toFixed(1)}`;
  robot.arm.movable.forEach((j, i) => { const a = Math.round(j.angle * 180 / Math.PI), s = $id('j' + i); if (s && +s.value !== a) s.value = a; if (s) s.nextElementSibling.textContent = a + '°'; });
  if (!running) return;
  if (next < balls.length && tip.distanceTo(balls[next].position) < .5) { balls[next].material.color.set(0x22a447); next++; sim.renderCallback(); }
  if (T.swings) { const a = robot.arm.movable[0].angle * 180 / Math.PI, s = a > 25 ? 1 : a < -25 ? -1 : 0; if (s && s !== side) { side = s; swings++; } }
}
function verdict() {
  const pos = (i) => getSimObject(i).position, near = (p, x, y, r) => Math.hypot(p.x - x, p.y - y) < r, C = T.check || {}, over = (a, b) => near(b, a.x, a.y, .3) && b.z - a.z > .3 && b.z - a.z < .55;
  if (T.balls && next < balls.length) return balls.length > 1 ? `The arm touched ${next} of ${balls.length} balls. The order matters.` : `The arm did not reach the ball. It stopped at x ${tip.x.toFixed(1)}, y ${tip.y.toFixed(1)}, z ${tip.z.toFixed(1)}.`;
  if (T.swings && swings < T.swings) return `The arm changed sides ${swings} times. It should do that ${T.swings} times.`;
  if (T.needs && !workspace.getAllBlocks(false).some((b) => b.type === T.needs && b.isEnabled())) return 'It works, but do it with a repeat block.';
  if (C.lift) { const w = new Vector3(); getSimObject(C.lift).getWorldPosition(w); if (!getSimObject(C.lift).attached) return 'The gripper is not holding the cube.'; if (w.z < .8) return 'The gripper holds the cube. Now lift it higher.'; }
  if (isAttached() && !C.lift && !T.free) return 'The gripper is still holding a cube. Open it at the end.';
  if (T.discs) { const left = T.discs.filter(([id, x, y]) => !(id ? [getSimObject(id)] : getSimObjects()).some((o) => near(o.position, x, y, .5) && o.position.z < .35)).length; if (left) return left === 1 && T.discs.length === 1 ? 'The cube is not on the disc yet.' : `${left} of ${T.discs.length} discs still need the right cube.`; }
  if (C.stack && !over(pos(C.stack[0]), pos(C.stack[1]))) return 'The cubes are not stacked yet.';
  if (C.tower) { const l = getSimObjects().map((o) => o.position).sort((a, b) => a.z - b.z); if (!l.every((p, i) => !i || over(l[i - 1], p))) return 'The cubes do not stand in one tower yet.'; }
  return '';
}

// ---- running a program
function home() { sim.robot.setPose(sim.robot.defaultPose); sim.robot.hand.movable.forEach((j) => j.setJointValue(j.states.opened)); }
function reset() { turnNo++; interpreter = null; sim.cancel(); sim.reset(); sim.resetSimObjects(true); home(); fresh(); workspace.highlightBlock(null); setGo(false); enablePointerEvents(); sim.renderCallback(); }
function stopped(problem) {
  interpreter = null; workspace.highlightBlock(null); setGo(false); enablePointerEvents();
  if (problem) return say(false, 'The program stopped', problem);
  if (T.free) return;
  const why = verdict(); if (why) return say(false, 'Not yet', why);
  say(true, 'Well done!', 'The task is complete.');
  if (!done) { done = true; parent.postMessage({ type: 'vacademy:complete', score: 1, maxScore: 1, wrong: 0 }, '*'); }
}
const PLAIN = { ungrippable: 'This object does not fit in the gripper from this side.', 'already gripping': 'The gripper is already holding something. Open it first.' };
function go() {
  if (running) { turnNo++; interpreter = null; sim.cancel(); workspace.highlightBlock(null); setGo(false); enablePointerEvents(); return; }
  if (!workspace.getTopBlocks(false).length) return say(false, 'No blocks yet', 'Drag some blocks into the program first.');
  $id('answer').hidden = true; reset(); tab('arm'); const me = ++turnNo, mine = () => me === turnNo; setGo(true); disablePointerEvents(); remControledSimObject();
  const step = () => { if (!mine() || !interpreter) return; interpreter.paused_ = false; try { if (!interpreter.run()) settle(Date.now()); } catch (e) { fail(e); } };
  const fail = (e) => { if (!mine()) return; console.error(e); const m = String((e && e.message) || e); stopped(PLAIN[m] || (/missing pose|outputConnection|null/.test(m) ? 'One "Move to" block has no place in it.' : 'Check the blocks and run it again.')); };
  const settle = (t) => { if (!mine()) return; if (!sim.getPhysicsDone() && Date.now() - t < 12000) return void setTimeout(() => settle(t), 200); stopped(); };
  try {
    JS.STATEMENT_PREFIX = 'highlightBlock(%1);\n'; JS.addReservedWords('highlightBlock,robot,holding');
    interpreter = new Interpreter(JS.workspaceToCode(workspace), (it, g) => {
      it.setProperty(g, 'highlightBlock', it.createNativeFunction((id) => { if (mine()) workspace.highlightBlock(String(id)); }));
      it.setProperty(g, 'holding', it.createNativeFunction(() => isAttached()));
      it.setProperty(g, 'robot', it.createNativeFunction((command, ...args) => { it.paused_ = true; sim.run(String(command), ...args).then(step, fail); }));
    });
  } catch (e) { return fail(e); }
  step();
}

// ---- moving by hand
function hand(robot) {
  const box = $id('joints'); robot.arm.movable.forEach((j, i) => {
    const l = document.createElement('label'), s = document.createElement('input'), o = document.createElement('output'), d = (v) => Math.round(v * 180 / Math.PI); l.append('Joint ' + (i + 1));
    Object.assign(s, { type: 'range', id: 'j' + i, min: d(j.limit.lower), max: d(j.limit.upper), step: 1 }); s.value = d(j.angle); s.oninput = () => { j.setJointValue(s.value * Math.PI / 180); sim.renderCallback(); }; l.append(s, o); box.append(l);
  });
  $id('handBtn').onclick = function () { const on = $id('hand').classList.toggle('open'); this.setAttribute('aria-expanded', on); fit(); };
  const grip = (f) => () => Promise.resolve(f.call(sim)).catch(() => {}); $id('gOpen').onclick = grip(sim.gripper_open); $id('gClose').onclick = grip(sim.gripper_close);
}

// ---- start
Simulation.getInstance().then((s) => {
  sim = s; scenery();
  workspace = Blockly.inject('blocks', { toolbox: TOOLS, media: 'media/', renderer: 'geras', grid: { spacing: 20, length: 3, colour: '#e3e6ec', snap: true }, move: { drag: true, scrollbars: true, wheel: true }, zoom: { controls: true, wheel: false, startScale: innerWidth < 820 ? .8 : .9, maxScale: 2, minScale: .4, pinch: true }, trashcan: true, collapse: false, theme: Blockly.Themes.Rocksi });
  workspace.addChangeListener((e) => {
    if (e.type === Blockly.Events.BLOCK_DELETE) return remSimObjects(e.ids);
    if (e.type !== Blockly.Events.BLOCK_CREATE) return;
    for (const id of e.ids) {
      const b = workspace.getBlockById(id); if (!b || b.type !== 'add_sim_object' || getSimObject(id)) continue;
      const p = b.getInputTargetBlock('POSE'), c = b.getInputTargetBlock('COLOUR'), z = b.getInputTargetBlock('SCALE');
      addSimObject(id, p ? ['X', 'Y', 'Z', 'ROLL', 'PITCH', 'YAW'].map((k) => +p.getFieldValue(k)) : undefined, !c ? undefined : c.type === 'colour_picker' ? c.getFieldValue('COLOUR') : randomColour(), b.getFieldValue('OBJECT_SHAPE'), z ? z.getFieldValue('NUM') : 1);
    }
  });
  const load = (xml) => { workspace.clear(); Blockly.Xml.domToWorkspace(Blockly.Xml.textToDom(xml), workspace); };
  load(starter()); addRenderCallback(watch); hand(s.robot); home();
  $id('go').onclick = go; $id('again').onclick = () => { $id('answer').hidden = true; reset(); };
  window.ARM = { sim, workspace, run: (steps) => { load(program(steps)); setTimeout(go, 300); }, verdict };
  addEventListener('resize', () => Blockly.svgResize(workspace)); tab('blocks');
  const ready = () => { $id('starting').remove(); sim.renderCallback(); setTimeout(() => { window.ROBOT_READY = true; }, 300); };
  window.ARM_LOADED ? ready() : (window.onArmLoaded = ready);
});
