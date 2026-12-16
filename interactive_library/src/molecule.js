import { Color, CylinderGeometry, Group, Mesh, MeshStandardMaterial, SphereGeometry, Vector3 } from 'three';
import { $, el, fail, fullScreen, loadJson, toggle } from './shell.js';
import { makeScene } from './scene.js';

const ATOMS = { H: ['Hydrogen', 0xffffff, 0.31, 1.1], C: ['Carbon', 0x424242, 0.76, 1.7], N: ['Nitrogen', 0x3050f8, 0.71, 1.55], O: ['Oxygen', 0xe53935, 0.66, 1.52] };
const ABOUT = {
  water: ['Water', 'H₂O', 'A bent molecule. The angle between the two O–H bonds is about 104.5°.'],
  co2: ['Carbon dioxide', 'CO₂', 'A straight (linear) molecule with two double bonds. The angle is 180°.'],
  ammonia: ['Ammonia', 'NH₃', 'Shaped like a low pyramid, with nitrogen at the top. The angle is about 107°.'],
  methane: ['Methane', 'CH₄', 'The simplest hydrocarbon. Four C–H bonds point to the corners of a tetrahedron, about 109.5° apart.'],
  ethanol: ['Ethanol', 'C₂H₅OH', 'An alcohol. Look for the –OH group at one end.'],
  benzene: ['Benzene', 'C₆H₆', 'A flat ring of six carbon atoms. All six C–C bonds are really the same length.'],
  toluene: ['Toluene', 'C₆H₅CH₃', 'A benzene ring with one –CH₃ group.'],
  glucose: ['Glucose', 'C₆H₁₂O₆', 'The sugar that cells use for energy. Five carbon atoms and one oxygen atom make its ring.'],
  aspirin: ['Aspirin', 'C₉H₈O₄', 'A common painkiller. It has a benzene ring, a –COOH group and an ester group.'],
  caffeine: ['Caffeine', 'C₈H₁₀N₄O₂', 'Found in tea and coffee. Two joined rings with four nitrogen atoms.'],
};

const start = async () => {
  const stage = $('#stage'), panel = $('#panel'), all = await loadJson('molecules.json');
  const { scene, camera, steps, draw, hit, onTap } = makeScene(stage, { distance: 4, near: 1, far: 12 });
  const ball = new SphereGeometry(1, 40, 28), rod = new CylinderGeometry(1, 1, 1, 18), group = new Group();
  scene.add(group);
  const paint = Object.fromEntries(Object.entries(ATOMS).map(([k, a]) => [k, new MeshStandardMaterial({ color: a[1], roughness: 0.4 })]));
  let name = 'water', full = false, spin = !matchMedia('(prefers-reduced-motion: reduce)').matches;

  const stick = (a, b, colour, r, shift) => {
    const m = new Mesh(rod, paint[colour]), d = b.clone().sub(a);
    m.position.copy(a).add(b).multiplyScalar(0.5).add(shift);
    m.scale.set(r, d.length(), r);
    m.quaternion.setFromUnitVectors(new Vector3(0, 1, 0), d.normalize());
    group.add(m);
  };
  const build = () => {
    group.clear(); group.rotation.set(0, 0, 0);
    const { a, b } = all[name], mid = a.reduce((v, [, x, y, z]) => v.add(new Vector3(x, y, z)), new Vector3()).divideScalar(a.length);
    const at = a.map(([, x, y, z]) => new Vector3(x, y, z).sub(mid));
    a.forEach(([s], i) => { const m = new Mesh(ball, paint[s]); m.position.copy(at[i]); m.scale.setScalar(full ? ATOMS[s][3] : 0.22 + ATOMS[s][2] * 0.28); m.userData.atom = s; group.add(m); });
    if (!full) b.forEach(([i, j, n]) => {
      const dir = at[j].clone().sub(at[i]).normalize(), side = new Vector3().crossVectors(dir, at[(i || 1) % at.length].clone().sub(at[i]).add(new Vector3(0.013, 0.021, 0.9)));
      side.normalize();
      const half = at[i].clone().add(at[j]).multiplyScalar(0.5);
      for (let k = 0; k < n; k += 1) {
        const shift = side.clone().multiplyScalar((k - (n - 1) / 2) * 0.19), r = n > 1 ? 0.06 : 0.09;
        stick(at[i], half, a[i][0], r, shift); stick(half, at[j], a[j][0], r, shift);
      }
    });
    const size = Math.max(...at.map((v) => v.length())) + (full ? 1.5 : 0.5);
    camera.position.setLength(size / Math.sin((40 * Math.PI) / 360));
    const count = a.reduce((c, [s]) => ({ ...c, [s]: (c[s] ?? 0) + 1 }), {});
    panel.replaceChildren(el('h2', { textContent: ABOUT[name][0] }), el('dl', {}, el('dt', { textContent: 'Formula' }), el('dd', { textContent: ABOUT[name][1] }), el('dt', { textContent: 'Atoms' }), el('dd', { textContent: String(a.length) })),
      el('p', { textContent: ABOUT[name][2] }),
      el('div', { className: 'list' }, ...Object.entries(count).map(([s, n]) => el('button', { onclick: () => flash(s) }, Object.assign(el('span', { className: 'dot' }), { style: `background:#${ATOMS[s][1].toString(16).padStart(6, '0')}` }), `${ATOMS[s][0]} × ${n}`))),
      el('p', { id: 'said', className: 'hint', textContent: 'Tap an atom to see what it is.' }));
    draw();
  };
  const flash = (s) => {
    Object.entries(paint).forEach(([k, m]) => { m.emissive = new Color(k === s ? 0xffc107 : 0); m.emissiveIntensity = 0.5; });
    $('#said').textContent = `${ATOMS[s][0]} (${s})`; draw();
    clearTimeout(flash.timer); flash.timer = setTimeout(() => { Object.values(paint).forEach((m) => { m.emissive = new Color(0); }); draw(); }, 1200);
  };
  onTap((e) => { const s = hit(e, group.children)?.object.userData.atom; if (s) flash(s); });
  stage.addEventListener('pointerdown', () => { spin = false; });
  steps.add(() => { if (!spin) return false; group.rotation.y += 0.006; return true; });

  Object.entries(ABOUT).forEach(([id, [label, formula]]) => $('#pick').append(el('option', { value: id, textContent: `${label} (${formula})` })));
  $('#pick').addEventListener('change', (e) => { name = e.target.value; build(); });
  toggle($('#full3d'), (on) => { full = on; build(); });
  build();
};
fullScreen($('#full'));
start().catch(fail);
