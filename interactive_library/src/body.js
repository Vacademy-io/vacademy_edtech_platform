import { Box3, Color, DoubleSide, MeshStandardMaterial, Plane, Vector3 } from 'three';
import { GLTFLoader } from 'three/examples/jsm/loaders/GLTFLoader.js';
import { $, el, fail, fullScreen, loadBytes, quiz, toggle } from './shell.js';
import { makeScene } from './scene.js';
import { BODIES } from './bodies.js';
import { make } from './made.js';

const start = async () => {
  const id = new URLSearchParams(location.search).get('model'), body = BODIES[id] ?? BODIES.skeleton, PARTS = body.parts;
  document.title = body.title;
  const stage = $('#stage'), panel = $('#panel');
  const { scene, camera, controls, renderer, steps, draw, hit, onTap } = makeScene(stage, { distance: 3.8, near: 0.5, far: 7, pan: true });
  renderer.localClippingEnabled = true;
  const model = body.make ? make[id]() : (await new GLTFLoader().parseAsync(await loadBytes(`${BODIES[id] ? id : 'skeleton'}.glb`), '')).scene;
  scene.add(model);
  const mesh = {}, kind = (p) => PARTS[p][3], half = [body.cut === 'front' ? new Plane(new Vector3(0, 0, -1), 0.12) : new Plane(new Vector3(-1, 0, 0), 0)];
  model.traverse((m) => {
    if (!m.isMesh) return;
    const part = PARTS[m.name] ? m.name : m.parent?.name;
    if (!PARTS[part]) return;
    m.material = new MeshStandardMaterial({ color: PARTS[part][1], roughness: 0.6, side: DoubleSide });
    m.userData.id = part; mesh[part] = m;
    const mid = new Box3().setFromObject(m).getCenter(new Vector3());
    m.userData.out = body.axis === 'z' ? new Vector3(0, 0, mid.z) : mid;
  });
  if (mesh[body.cut]) half[0].constant = new Box3().setFromObject(mesh[body.cut]).getCenter(new Vector3()).x;
  const gone = Object.keys(PARTS).filter((p) => !mesh[p]);
  if (gone.length) console.warn('missing parts', gone);

  let open = false, lit = [];
  const ghost = (p) => kind(p) === 'ghost';
  const paint = () => {
    for (const [p, m] of Object.entries(mesh)) {
      const on = lit.includes(p), cover = open && kind(p) === 'cover';
      const faint = ghost(p) || (lit.length && !on) || (cover && !body.cut && !on), glass = kind(p) === 'glass' && !on;
      const see = Boolean(faint || glass), mat = m.material;
      mat.emissive = new Color(on ? PARTS[p][1] : 0); mat.emissiveIntensity = 0.3;
      mat.transparent = see; mat.depthWrite = !see;
      mat.opacity = see ? (ghost(p) ? 0.13 : glass && !faint ? 0.35 : body.cut || kind(p) !== 'cover' ? 0.16 : 0.1) : 1;
      mat.clippingPlanes = cover && body.cut ? half : null;
      m.renderOrder = see ? 2 : 1; mat.needsUpdate = true;
    }
    draw();
  };
  const light = (ids) => { lit = ids; paint(); };
  const names = Object.keys(PARTS).filter((p) => mesh[p] && !ghost(p));
  const list = () => el('div', { className: 'list' }, ...names.map((p) =>
    Object.assign(el('button', { onclick: () => show(p) }, Object.assign(el('span', { className: 'dot' }), { style: `background:#${PARTS[p][1].toString(16).padStart(6, '0')}` }), PARTS[p][0]), { ariaPressed: String(lit[0] === p && lit.length === 1) })));
  const show = (p) => {
    light(p ? [p] : []);
    panel.replaceChildren(el('h2', { textContent: p ? PARTS[p][0] : body.title }), el('p', { textContent: p ? PARTS[p][2] : body.say }),
      ...(p ? [el('button', { className: 'btn', textContent: 'Show all', onclick: () => show(null) })] : [el('p', { className: 'hint', textContent: 'Turn it with one finger or the mouse. Tap a part, or choose one here.' })]), list());
    panel.scrollTop = 0;
  };

  const inside = $('#inside'), path = $('#path'), apart = $('#apart'), test = $('#quiz');
  const stopOther = (keep) => [path, test].forEach((b) => b !== keep && b.getAttribute('aria-pressed') === 'true' && b.click());
  if (body.path) {
    const [label, trip] = body.path;
    let step = 0;
    const go = () => {
      const [ids, text] = trip[step];
      light(ids);
      panel.replaceChildren(el('p', { className: 'hint', textContent: `Step ${step + 1} of ${trip.length}` }), el('h2', { textContent: ids.map((i) => PARTS[i][0]).join(', ') }), el('p', { textContent: text }),
        el('button', { className: 'btn', textContent: 'Back', disabled: !step, onclick: () => { step -= 1; go(); } }), ' ',
        el('button', { className: 'btn', textContent: step === trip.length - 1 ? 'Start again' : 'Next', onclick: () => { step = (step + 1) % trip.length; go(); } }));
    };
    path.textContent = label;
    toggle(path, (on) => { if (on) { stopOther(path); step = 0; go(); } else show(null); });
  } else path.remove();

  if (Object.values(PARTS).some((p) => p[3] === 'cover')) { open = Boolean(body.opened); toggle(inside, (on) => { open = on; paint(); }, open); } else inside.remove();
  let spread = 0, goal = 0;
  if (body.apart) toggle(apart, (on) => { goal = on ? body.apart : 0; draw(); }); else apart.remove();
  steps.add(() => {
    if (Math.abs(goal - spread) < 0.002) return false;
    spread += (goal - spread) * 0.14;
    Object.values(mesh).forEach((m) => m.position.copy(m.userData.out).multiplyScalar(spread));
    return true;
  });

  const game = quiz({ items: names.filter((p) => kind(p) !== 'plain'), nameOf: (p) => PARTS[p][0], panel, verb: 'Tap', onAsk: () => light([]), onEnd: () => show(null) });
  onTap((event) => {
    const all = names.map((p) => mesh[p]), seen = all.filter((m) => !m.material.transparent);
    const at = hit(event, seen.length && !lit.length ? seen : all, (h) => !h.object.material.clippingPlanes || half[0].distanceToPoint(h.point) >= 0) ?? hit(event, all);
    const p = at?.object.userData.id ?? null;
    if (game.running) { if (p) { const a = game.answer(p); if (a) light([a]); } return; }
    if (path.getAttribute('aria-pressed') !== 'true') show(p);
  });
  toggle(test, (on) => { if (on) { stopOther(test); game.start(); } else game.stop(); });
  if (body.angle) camera.position.set(...body.angle).setLength(3.8);
  if (body.make) $('footer span').textContent = 'Model made by Vacademy. Not to scale.';
  controls.update();
  show(null);
};
fullScreen($('#full'));
start().catch(fail);
