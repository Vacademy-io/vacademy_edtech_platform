import { Color, MeshStandardMaterial, DoubleSide } from 'three';
import { GLTFLoader } from 'three/examples/jsm/loaders/GLTFLoader.js';
import { $, el, fail, fullScreen, loadBytes, quiz, toggle } from './shell.js';
import { makeScene } from './scene.js';

const RICH = 0xc62828, POOR = 0x3f51b5;
const PARTS = {
  right_atrium: ['Right atrium', 0x7986cb, 'Receives oxygen-poor blood from the body through the two venae cavae.'],
  right_ventricle: ['Right ventricle', 0x5c6bc0, 'Pumps oxygen-poor blood to the lungs.'],
  left_atrium: ['Left atrium', 0xe57373, 'Receives oxygen-rich blood from the lungs through the pulmonary veins.'],
  left_ventricle: ['Left ventricle', 0xd84343, 'Pumps oxygen-rich blood to the whole body. It has the thickest wall because it pushes blood the farthest.'],
  aorta: ['Aorta', 0xb71c1c, 'The largest artery. It carries oxygen-rich blood from the left ventricle to the body.'],
  pulmonary_artery: ['Pulmonary artery', 0x3949ab, 'Carries oxygen-poor blood from the right ventricle to the lungs. It is an artery because it leads away from the heart.'],
  pulmonary_veins: ['Pulmonary veins', 0xef5350, 'Four veins that bring oxygen-rich blood from the lungs to the left atrium.'],
  superior_vena_cava: ['Superior vena cava', 0x283593, 'Brings oxygen-poor blood from the head, arms and upper body.'],
  inferior_vena_cava: ['Inferior vena cava', 0x1a237e, 'Brings oxygen-poor blood from the legs and lower body.'],
  tricuspid_valve: ['Tricuspid valve', 0xfff176, 'Between the right atrium and right ventricle. It stops blood flowing back.'],
  pulmonary_valve: ['Pulmonary valve', 0xffe082, 'Between the right ventricle and the pulmonary artery.'],
  mitral_valve: ['Mitral (bicuspid) valve', 0xffd54f, 'Between the left atrium and left ventricle.'],
  aortic_valve: ['Aortic valve', 0xffecb3, 'Between the left ventricle and the aorta.'],
  papillary_muscles: ['Papillary muscles', 0xbc8f8f, 'Small muscles inside the ventricles that hold the valve flaps in place.'],
  coronary_arteries: ['Coronary arteries', 0xff1744, 'Supply the heart muscle itself with oxygen-rich blood. A blockage here causes a heart attack.'],
  cardiac_veins: ['Cardiac veins', 0x536dfe, 'Collect oxygen-poor blood from the heart muscle and return it to the right atrium.'],
};
const WALLS = ['right_atrium', 'left_atrium', 'right_ventricle', 'left_ventricle'];
const COVER = [...WALLS, 'coronary_arteries', 'cardiac_veins'];
const FLOW = [
  [['superior_vena_cava', 'inferior_vena_cava'], POOR, 'Oxygen-poor blood comes back from the body through the venae cavae.'],
  [['right_atrium'], POOR, 'It enters the right atrium.'],
  [['tricuspid_valve', 'right_ventricle'], POOR, 'The tricuspid valve opens and blood fills the right ventricle.'],
  [['pulmonary_valve', 'pulmonary_artery'], POOR, 'The right ventricle squeezes. Blood goes through the pulmonary valve and artery to the lungs, where it picks up oxygen.'],
  [['pulmonary_veins'], RICH, 'Oxygen-rich blood returns from the lungs through the four pulmonary veins.'],
  [['left_atrium'], RICH, 'It enters the left atrium.'],
  [['mitral_valve', 'left_ventricle'], RICH, 'The mitral valve opens and blood fills the left ventricle.'],
  [['aortic_valve', 'aorta'], RICH, 'The left ventricle squeezes hard. Blood goes through the aortic valve into the aorta and out to the whole body.'],
];
const inner = (id) => /valve|papillary/.test(id);

const start = async () => {
  const stage = $('#stage'), panel = $('#panel');
  const { scene, camera, controls, steps, draw, hit, onTap } = makeScene(stage, { distance: 3.6, near: 1.2, far: 6 });
  const model = (await new GLTFLoader().parseAsync(await loadBytes('heart.glb'), '')).scene;
  scene.add(model);
  const mesh = {};
  model.traverse((m) => {
    if (!m.isMesh) return;
    const id = PARTS[m.name] ? m.name : m.parent?.name;
    if (!PARTS[id]) return;
    m.material = new MeshStandardMaterial({ color: PARTS[id][1], roughness: 0.55, side: DoubleSide });
    m.userData.id = id; mesh[id] = m;
  });
  const gone = Object.keys(PARTS).filter((id) => !mesh[id]);
  if (gone.length) console.warn('missing parts', gone);

  let open = false, lit = [], colour = null;
  const paint = () => {
    for (const [id, m] of Object.entries(mesh)) {
      const on = lit.includes(id), see = (lit.length > 0 && !on) || (open && COVER.includes(id) && !on);
      const deep = lit.some(inner);
      m.material.color = new Color(on && colour ? colour : PARTS[id][1]);
      m.material.emissive = new Color(on ? (colour ?? PARTS[id][1]) : 0); m.material.emissiveIntensity = 0.35;
      m.material.transparent = see; m.material.depthWrite = !see;
      m.material.opacity = see ? (lit.length && (deep || open) && COVER.includes(id) ? 0.1 : 0.22) : 1;
      m.renderOrder = see ? 2 : 1; m.material.needsUpdate = true;
    }
    draw();
  };
  const light = (ids, c = null) => { lit = ids; colour = c; paint(); };

  const list = () => el('div', { className: 'list' }, ...Object.entries(PARTS).map(([id, [name, c]]) =>
    Object.assign(el('button', { onclick: () => show(id) }, Object.assign(el('span', { className: 'dot' }), { style: `background:#${c.toString(16).padStart(6, '0')}` }), name), { ariaPressed: String(lit[0] === id && lit.length === 1) })));
  const show = (id) => {
    light(id ? [id] : []);
    panel.replaceChildren(el('h2', { textContent: id ? PARTS[id][0] : 'The human heart' }),
      el('p', { textContent: id ? PARTS[id][2] : 'Turn it with one finger or the mouse. Tap a part, or choose one here.' }), list());
    panel.scrollTop = 0;
  };
  const buttons = ['inside', 'flow', 'quiz'].map((id) => $(`#${id}`));
  const off = (keep) => buttons.forEach((b) => b !== keep && b.id !== 'inside' && b.getAttribute('aria-pressed') === 'true' && b.click());

  let step = 0;
  const flow = () => {
    const [ids, c, text] = FLOW[step];
    light(ids, c);
    panel.replaceChildren(el('p', { className: 'hint', textContent: `Step ${step + 1} of ${FLOW.length}` }), el('h2', { textContent: ids.map((i) => PARTS[i][0]).join(' and ') }), el('p', { textContent: text }),
      el('p', { className: c === RICH ? 'bad' : '', textContent: c === RICH ? 'Oxygen-rich blood' : 'Oxygen-poor blood', style: `color:#${c.toString(16)}` }),
      el('button', { className: 'btn', textContent: 'Back', disabled: !step, onclick: () => { step -= 1; flow(); } }), ' ',
      el('button', { className: 'btn', textContent: step === FLOW.length - 1 ? 'Start again' : 'Next', onclick: () => { step = (step + 1) % FLOW.length; flow(); } }));
  };

  const game = quiz({ items: WALLS.concat('aorta', 'pulmonary_artery', 'superior_vena_cava', 'inferior_vena_cava', 'pulmonary_veins', 'coronary_arteries'), nameOf: (id) => PARTS[id][0], panel, verb: 'Tap', onAsk: () => light([]), onEnd: () => show(null) });
  onTap((event) => {
    const all = Object.values(mesh), solid = all.filter((m) => !m.material.transparent);
    const id = (hit(event, solid.length && !lit.length ? solid : all) ?? hit(event, all))?.object.userData.id ?? null;
    if (game.running) { if (id) { const a = game.answer(id); if (a) light([a]); } return; }
    if ($('#flow').getAttribute('aria-pressed') !== 'true') show(id);
  });

  toggle($('#inside'), (on) => { open = on; paint(); });
  toggle($('#flow'), (on) => { if (on) { off($('#flow')); step = 0; flow(); } else show(null); });
  toggle($('#quiz'), (on) => { if (on) { off($('#quiz')); game.start(); } else game.stop(); });

  // A quiet beat, unless the person asked for less motion.
  if (!matchMedia('(prefers-reduced-motion: reduce)').matches) {
    steps.add((time) => {
      const t = (time % 1100) / 1100, beat = Math.exp(-((t - 0.15) ** 2) / 0.004) + 0.6 * Math.exp(-((t - 0.38) ** 2) / 0.005);
      model.scale.setScalar(1 + 0.018 * beat);
    });
  }
  camera.position.set(0.45, 0.15, 3.6); controls.update();
  show(null);
};
fullScreen($('#full'));
start().catch(fail);
