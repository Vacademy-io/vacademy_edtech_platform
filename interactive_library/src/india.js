import { $, el, fail, fullScreen, loadJson, quiz, toggle } from './shell.js';
import { decode } from './topo.js';

const SVG = 'http://www.w3.org/2000/svg';
const svg = (tag, attrs = {}) => { const n = document.createElementNS(SVG, tag); Object.entries(attrs).forEach(([k, v]) => n.setAttribute(k, v)); return n; };
const COLOURS = ['#c5cae9', '#b2dfdb', '#ffe0b2', '#f8bbd0', '#dcedc8', '#d1c4e9'];
const K = Math.cos((22 * Math.PI) / 180);
const X = (lon) => (lon - 67.5) * K * 30, Y = (lat) => (37.8 - lat) * 30;

const start = async () => {
  const data = await loadJson('india.json'), states = decode(data, 'states');
  const stage = $('#stage'), panel = $('#panel');
  const full = { x: 0, y: 0, w: X(98), h: Y(6.2) };
  let view = { ...full };
  const map = svg('svg', { role: 'img', 'aria-label': 'Map of India with its states and union territories' });
  const setView = () => map.setAttribute('viewBox', `${view.x} ${view.y} ${view.w} ${view.h}`);
  setView();
  stage.append(map);
  const land = svg('g'), water = svg('g', { fill: 'none', stroke: '#0277bd', 'stroke-width': 2, 'stroke-linejoin': 'round', style: 'pointer-events:none' }), words = svg('g', { style: 'pointer-events:none', 'text-anchor': 'middle' });
  map.append(land, water, words);

  states.sort((a, b) => a.n.localeCompare(b.n));
  states.forEach((s) => {
    const near = states.filter((o) => o.fill && [...s.edges].some((e) => o.edges.has(e))).map((o) => o.fill);
    s.fill = COLOURS.find((c) => !near.includes(c)) ?? COLOURS[0]; // neighbours never share a colour
    const d = s.polygons.map((p) => p.map((ring) => `M${ring.map(([x, y]) => `${X(x).toFixed(1)} ${Y(y).toFixed(1)}`).join('L')}Z`).join('')).join('');
    s.path = svg('path', { d, fill: s.fill, stroke: '#546e7a', 'stroke-width': 1, 'fill-rule': 'evenodd', 'vector-effect': 'non-scaling-stroke', style: 'cursor:pointer' });
    land.append(s.path);
    // Small places get a ring that is easy to touch.
    const wide = (s.box[2] - s.box[0]) * 30, big = s.polygons.reduce((a, b) => (b[0].length > a[0].length ? b : a))[0];
    s.mid = big.reduce(([a, b], [x, y]) => [a + x / big.length, b + y / big.length], [0, 0]);
    if (wide < 40 || /^(Lakshadweep|Puducherry|Dadra)/.test(s.n)) {
      s.ring = svg('circle', { cx: X(s.mid[0]), cy: Y(s.mid[1]), r: 11, fill: 'rgba(255,255,255,.35)', stroke: '#546e7a', 'stroke-dasharray': '3 2', style: 'cursor:pointer' });
      land.append(s.ring);
    }
  });
  states.forEach((s) => s.ring && land.append(s.ring));
  data.rivers.forEach((r) => r.l.forEach((line) => water.append(svg('polyline', { points: line.map(([x, y]) => `${X(x).toFixed(1)},${Y(y).toFixed(1)}`).join(' '), 'vector-effect': 'non-scaling-stroke' }))));
  // Words keep the same size on screen at every zoom; one that would cover another waits for a closer look.
  const label = (text, x, y, group, look) => {
    const node = svg('text', { x, y, stroke: '#fff', 'paint-order': 'stroke', 'stroke-linejoin': 'round', ...look });
    node.textContent = text;
    group.append(node);
    return { node, x, y, text };
  };
  const size = (s) => (s.box[2] - s.box[0]) * (s.box[3] - s.box[1]);
  const stateWords = [...states].sort((a, b) => size(b) - size(a)).map((s) => ({ ...label(s.n, X(s.mid[0]), Y(s.mid[1]) + (s.ring ? 20 : 0), words, { fill: '#1f2937', 'font-weight': 600 }), room: s.ring ? 90 : (s.box[2] - s.box[0]) * K * 30 * 1.15 }));
  const riverWords = data.rivers.map((r) => {
    const line = r.l.reduce((a, b) => (b.length > a.length ? b : a)), [x, y] = line[Math.floor(line.length / 2)];
    return label(r.n, X(x), Y(y), water, { fill: '#01579b', 'font-style': 'italic', 'text-anchor': 'middle' });
  });
  const place = () => {
    const px = 1 / (map.getScreenCTM()?.a || 1), taken = [];
    const put = (list, high) => list.forEach(({ node, x, y, text, room }) => {
      const w = text.length * 6.4 * px, h = high * px, box = [x - w / 2, y - h, x + w / 2, y + h * 0.3];
      const fits = (room === undefined || w <= room * 1.25) && !taken.some((t) => box[0] < t[2] && box[2] > t[0] && box[1] < t[3] && box[3] > t[1]);
      node.style.display = fits ? '' : 'none';
      if (!fits) return;
      taken.push(box);
      node.setAttribute('font-size', 12 * px); node.setAttribute('stroke-width', 3 * px);
    });
    if (words.style.display !== 'none') put(stateWords, 12);
    if (water.style.display !== 'none') put(riverWords, 12);
  };
  new ResizeObserver(place).observe(stage);

  let picked = null, blank = false;
  const paint = () => states.forEach((s) => s.path.setAttribute('fill', s === picked ? '#ffca28' : blank ? '#fff' : s.fill));
  const intro = () => panel.replaceChildren(el('h2', { textContent: 'India' }), el('p', { textContent: '28 states and 8 union territories. Tap one to see its capital.' }));
  const show = (s) => {
    picked = s; paint();
    if (!s) return intro();
    panel.replaceChildren(el('h2', { textContent: s.n }), el('dl', {}, el('dt', { textContent: 'Type' }), el('dd', { textContent: s.t }), el('dt', { textContent: 'Capital' }), el('dd', { textContent: s.c })));
  };
  const game = quiz({ items: states, nameOf: (s) => s.n, panel, rounds: 10, onAsk: () => { picked = null; paint(); }, onEnd: () => show(null) });

  // Drag to move, pinch or wheel to zoom, tap to choose.
  const fingers = new Map(); let moved = 0;
  const zoom = (k, cx, cy) => {
    const w = Math.min(full.w, Math.max(full.w / 8, view.w * k)), r = w / view.w;
    view = { x: cx - (cx - view.x) * r, y: cy - (cy - view.y) * r, w, h: view.h * r }; keep();
  };
  const keep = () => { view.x = Math.max(0, Math.min(full.w - view.w, view.x)); view.y = Math.max(0, Math.min(full.h - view.h, view.y)); setView(); place(); };
  const toMap = (e) => { const p = map.createSVGPoint(); p.x = e.clientX; p.y = e.clientY; return p.matrixTransform(map.getScreenCTM().inverse()); };
  map.addEventListener('pointerdown', (e) => { map.setPointerCapture(e.pointerId); fingers.set(e.pointerId, e); if (fingers.size === 1) moved = 0; });
  map.addEventListener('pointermove', (e) => {
    const before = fingers.get(e.pointerId); if (!before) return;
    const scale = map.getScreenCTM().a;
    if (fingers.size === 1) { moved += Math.hypot(e.clientX - before.clientX, e.clientY - before.clientY); view.x -= (e.clientX - before.clientX) / scale; view.y -= (e.clientY - before.clientY) / scale; keep(); }
    else {
      const other = [...fingers.values()].find((f) => f.pointerId !== e.pointerId), gap = (f) => Math.hypot(f.clientX - other.clientX, f.clientY - other.clientY) || 1;
      const mid = toMap({ clientX: (e.clientX + other.clientX) / 2, clientY: (e.clientY + other.clientY) / 2 });
      moved = 99; zoom(gap(before) / gap(e), mid.x, mid.y);
    }
    fingers.set(e.pointerId, e);
  });
  const lift = (e) => {
    const was = fingers.delete(e.pointerId);
    if (!was || fingers.size || moved > 8 || e.type === 'pointercancel') return;
    const under = document.elementFromPoint(e.clientX, e.clientY), s = states.find((x) => x.path === under || x.ring === under) ?? null;
    if (!game.running) return show(s);
    if (!s) return;
    const answer = game.answer(s);
    if (answer) { picked = answer; paint(); }
  };
  map.addEventListener('pointerup', lift); map.addEventListener('pointercancel', lift);
  map.addEventListener('wheel', (e) => { e.preventDefault(); const p = toMap(e); zoom(e.deltaY > 0 ? 1.15 : 0.87, p.x, p.y); }, { passive: false });
  $('#in').onclick = () => zoom(0.7, view.x + view.w / 2, view.y + view.h / 2);
  $('#out').onclick = () => zoom(1.4, view.x + view.w / 2, view.y + view.h / 2);

  words.style.display = water.style.display = 'none';
  const names = toggle($('#labels'), (on) => { words.style.display = on ? '' : 'none'; place(); });
  toggle($('#rivers'), (on) => { water.style.display = on ? '' : 'none'; place(); });
  toggle($('#blank'), (on) => { blank = on; paint(); });
  toggle($('#quiz'), (on) => { if (on) names(false); $('#labels').disabled = on; on ? game.start() : game.stop(); });
  intro();
};
fullScreen($('#full'));
start().catch(fail);
