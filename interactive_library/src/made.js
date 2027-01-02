/** Models we draw ourselves: two cells and DNA. Each returns a group with one mesh per part, named like the part. */
import { CapsuleGeometry, CatmullRomCurve3, CylinderGeometry, Group, Matrix4, Mesh, Quaternion, SphereGeometry, TorusGeometry, TubeGeometry, Vector3, Euler } from 'three';
import { mergeGeometries } from 'three/examples/jsm/utils/BufferGeometryUtils.js';
import { RoundedBoxGeometry } from 'three/examples/jsm/geometries/RoundedBoxGeometry.js';

const at = (geometry, [x, y, z], turn = [0, 0, 0], size = [1, 1, 1]) => {
  const g = geometry.index ? geometry.toNonIndexed() : geometry.clone();
  g.deleteAttribute('uv');
  return g.applyMatrix4(new Matrix4().compose(new Vector3(x, y, z), new Quaternion().setFromEuler(new Euler(...turn)), new Vector3(...size)));
};
const build = (parts) => {
  const group = new Group();
  for (const [name, pieces] of Object.entries(parts)) { const m = new Mesh(mergeGeometries(pieces)); m.name = name; group.add(m); }
  return group;
};
// The same "random" places every time, so every student sees the same cell.
const dice = (seed) => () => { seed = (seed * 16807) % 2147483647; return seed / 2147483647; };
const ball = (r, d = 32) => new SphereGeometry(r, d, Math.round(d * 0.7));

/** A wavy sheet bent around a centre, for the endoplasmic reticulum. */
const sheet = (c, r, from, to, high, wave) => {
  const points = [];
  for (let i = 0; i <= 24; i += 1) { const a = from + ((to - from) * i) / 24, q = r + Math.sin(i * 1.1) * wave; points.push(new Vector3(c[0] + Math.cos(a) * q, c[1] + Math.sin(a) * q, c[2])); }
  return at(new TubeGeometry(new CatmullRomCurve3(points), 60, 0.028, 8), [0, 0, c[2] * (1 - high)], [0, 0, 0], [1, 1, high]);
};
const er = (c, r, from, to) => [0, 1, 2, 3].map((k) => sheet(c, r + k * 0.085, from + k * 0.08, to - k * 0.08, 4, 0.012));
const golgi = (p, turn) => [0, 1, 2, 3, 4].map((k) => {
  const wide = 0.2 - Math.abs(k - 2) * 0.022;
  return at(new TorusGeometry(wide, 0.02, 10, 30, Math.PI * 0.8), [p[0] + Math.sin(-turn) * k * 0.055, p[1] + Math.cos(turn) * k * 0.055, p[2]], [0, 0, turn + Math.PI * 0.1], [1, 0.55, 3.2]);
}).concat([0, 1, 2].map((k) => at(ball(0.028, 12), [p[0] + 0.24 * Math.cos(k * 1.3), p[1] + 0.29 + 0.05 * k, p[2] + 0.04 * k])));
const beans = (places) => places.map(([x, y, z, a, b = 0]) => at(new CapsuleGeometry(0.075, 0.17, 10, 20), [x, y, z], [b, 0, a]));
const dots = (n, seed, ok, [w, h, d]) => {
  const roll = dice(seed), out = [];
  while (out.length < n) { const p = [(roll() - 0.5) * w, (roll() - 0.5) * h, (roll() - 0.5) * d]; if (ok(...p)) out.push(at(ball(0.013, 8), p)); }
  return out;
};
const clear = (x, y, z, list) => list.every(([a, b, c, r]) => Math.hypot(x - a, y - b, z - c) > r);

const plant = () => {
  const N = [0.62, 0.32, -0.12], solid = [[...N, 0.36], [-0.35, 0, -0.1, 0.62]];
  return build({
    wall: [at(new RoundedBoxGeometry(2.3, 1.66, 1.4, 4, 0.16), [0, 0, 0]), at(new RoundedBoxGeometry(2.17, 1.53, 1.27, 4, 0.13), [0, 0, 0])],
    membrane: [at(new RoundedBoxGeometry(2.13, 1.49, 1.23, 4, 0.13), [0, 0, 0]), at(new RoundedBoxGeometry(2.1, 1.46, 1.2, 4, 0.12), [0, 0, 0])],
    vacuole: [at(ball(0.5, 48), [-0.36, 0.02, -0.12], [0, 0, 0.12], [1.12, 0.92, 0.8])],
    nucleus: [at(new SphereGeometry(0.27, 48, 32, 2.3, Math.PI * 1.55), N)], nucleolus: [at(ball(0.1, 24), [N[0] + 0.02, N[1], N[2] + 0.1])],
    er: er(N, 0.33, Math.PI * 0.95, Math.PI * 1.75), golgi: golgi([0.48, -0.56, 0.02], 0.1),
    chloroplasts: [[-0.82, 0.55, 0.05, 0.3], [-0.2, 0.62, -0.05, 0], [0.25, 0.6, 0.1, -0.2], [-0.85, -0.52, 0.1, -0.5], [-0.3, -0.6, 0.02, 0.1], [0.9, -0.1, 0.0, 1.4]].flatMap(([x, y, z, a]) => [at(ball(0.15, 28), [x, y, z], [0, 0, a], [1.15, 0.62, 0.75])]),
    mitochondria: beans([[0.1, -0.42, 0.12, 1.2], [0.88, -0.52, 0.05, 0.3], [0.12, 0.28, 0.1, 0.2]]),
    ribosomes: dots(90, 11, (x, y, z) => clear(x, y, z, solid), [1.95, 1.3, 0.5]),
  });
};
const animal = () => {
  const N = [0.05, 0.1, -0.15], egg = [1.18, 0.95, 0.85];
  const shell = (r) => { const g = ball(r, 64), p = g.attributes.position; for (let i = 0; i < p.count; i += 1) { const x = p.getX(i), y = p.getY(i), z = p.getZ(i), k = 1 + 0.035 * Math.sin(3.2 * x + 1.7 * y) + 0.03 * Math.cos(4.1 * y - 2.3 * z); p.setXYZ(i, x * k, y * k, z * k); } g.computeVertexNormals(); return at(g, [0, 0, 0], [0, 0, 0], egg); };
  const tube = (p, turn) => Array.from({ length: 9 }, (_, i) => { const a = (i / 9) * Math.PI * 2, v = new Vector3(Math.cos(a) * 0.05, 0, Math.sin(a) * 0.05).applyEuler(new Euler(...turn)); return at(new CylinderGeometry(0.016, 0.016, 0.2, 8), [p[0] + v.x, p[1] + v.y, p[2] + v.z], turn); });
  return build({
    membrane: [shell(1), shell(0.965)],
    nucleus: [at(new SphereGeometry(0.33, 48, 32, 2.3, Math.PI * 1.55), N)], nucleolus: [at(ball(0.12, 24), [N[0] + 0.02, N[1], N[2] + 0.12])],
    er: er(N, 0.4, Math.PI * 0.75, Math.PI * 1.5), golgi: golgi([0.6, 0.15, 0.02], -0.7),
    mitochondria: beans([[-0.72, 0.4, 0.02, 0.9], [0.5, -0.48, 0.05, 1.1], [-0.15, 0.66, 0.0, 1.5], [0.85, -0.12, 0.0, 0.2], [-0.2, -0.66, 0.04, 1.4]]),
    lysosomes: [[0.2, -0.45, 0.1], [0.48, 0.6, 0.02], [-0.85, -0.02, 0.05]].map((p) => at(ball(0.07, 24), p)),
    vacuoles: [[-0.45, 0.62, 0.0, 0.09], [0.82, 0.3, 0.0, 0.07], [-0.62, -0.45, 0.05, 0.1]].map(([x, y, z, r]) => at(ball(r, 24), [x, y, z])),
    centrioles: [...tube([-0.55, 0.18, 0.1], [0, 0, 0.5]), ...tube([-0.42, 0.34, 0.1], [1.3, 0, 0.2])],
    ribosomes: dots(110, 7, (x, y, z) => Math.hypot(x / 1.05, y / 0.83) < 1 && clear(x, y, z, [[...N, 0.4]]), [2.1, 1.7, 0.4]),
  });
};
const dna = () => {
  const R = 0.42, H = 2.15, turns = 2.2, pairs = 23, order = 'AGTCCATGGATCAGTTCGACTAG', P = { A: 'adenine', T: 'thymine', G: 'guanine', C: 'cytosine' }, mate = { A: 'T', T: 'A', G: 'C', C: 'G' };
  const side = (t, shift) => new Vector3(Math.cos(t * turns * Math.PI * 2 + shift) * R, (t - 0.5) * H, Math.sin(t * turns * Math.PI * 2 + shift) * R), gap = 2.4;
  const line = (shift) => [at(new TubeGeometry(new CatmullRomCurve3(Array.from({ length: 90 }, (_, i) => side(i / 89, shift))), 260, 0.05, 12), [0, 0, 0])];
  const parts = { backbone_a: line(0), backbone_b: line(gap), adenine: [], thymine: [], guanine: [], cytosine: [] };
  const rod = (a, b) => { const d = b.clone().sub(a), g = new CylinderGeometry(0.036, 0.036, d.length(), 12), m = a.clone().add(b).multiplyScalar(0.5); g.applyQuaternion(new Quaternion().setFromUnitVectors(new Vector3(0, 1, 0), d.normalize())); return at(g, m.toArray()); };
  for (let i = 0; i < pairs; i += 1) {
    const t = (i + 0.5) / pairs, a = side(t, 0), b = side(t, gap), big = 'AG'.includes(order[i]) ? 0.55 : 0.4, cut = a.clone().lerp(b, big), cut2 = a.clone().lerp(b, big + 0.05);
    parts[P[order[i]]].push(rod(a, cut)); parts[P[mate[order[i]]]].push(rod(cut2, b));
  }
  return build(parts);
};
export const make = { 'plant-cell': plant, 'animal-cell': animal, dna };
