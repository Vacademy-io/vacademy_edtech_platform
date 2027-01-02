import { $, el, fail, fullScreen, loadJson, toggle } from './shell.js';
import { decode } from './topo.js';
import { MAPS } from './maps.js';

const SVG = 'http://www.w3.org/2000/svg';
const svg = (tag, attrs = {}, text) => { const n = document.createElementNS(SVG, tag); Object.entries(attrs).forEach(([k, v]) => n.setAttribute(k, v)); if (text !== undefined) n.textContent = text; return n; };
const BRAND = '#3949ab', GOOD = '#15803d', BAD = '#b91c1c';
const shuffle = (list) => list.map((v) => [Math.random(), v]).sort((a, b) => a[0] - b[0]).map(([, v]) => v);

/** A drawn map of India or the world, without any names. */
const drawMap = async (set) => {
  const world = set.map === 'world', data = await loadJson(world ? 'world.json' : 'india.json'), shapes = decode(data, Object.keys(data.objects)[0]);
  const k = world ? 1 : Math.cos((22 * Math.PI) / 180), u = world ? 5 : 44;
  const X = (lon) => (lon - (world ? -180 : 67.5)) * k * u, Y = (lat) => ((world ? 90 : 37.8) - lat) * u;
  const land = svg('g');
  land.append(svg('rect', { x: 0, y: 0, width: X(world ? 180 : 98), height: Y(world ? -90 : 6.2), fill: '#dcecf7' }));
  shapes.forEach((s) => land.append(svg('path', { d: s.polygons.map((p) => p.map((ring) => `M${ring.map(([x, y]) => `${X(x).toFixed(1)} ${Y(y).toFixed(1)}`).join('L')}Z`).join('')).join(''), fill: '#fffdf5', stroke: world ? '#b0bec5' : '#78909c', 'stroke-width': world ? 0.6 : 1, 'fill-rule': 'evenodd', 'vector-effect': 'non-scaling-stroke' })));
  (data.rivers ?? []).forEach((r) => r.l.forEach((line) => land.append(svg('polyline', { points: line.map(([x, y]) => `${X(x).toFixed(1)},${Y(y).toFixed(1)}`).join(' '), fill: 'none', stroke: '#90caf9', 'stroke-width': 1.5, 'vector-effect': 'non-scaling-stroke' }))));
  return { ...set, w: X(world ? 180 : 98), h: Y(world ? -90 : 6.2), back: land, near: world ? 55 : 70, items: set.places.map(([n, lon, lat, t]) => ({ n, t, x: X(lon), y: Y(lat) })) };
};
const drawPicture = async (id) => {
  const d = await loadJson(`${id}.json`);
  return { ...d, back: svg('image', { href: `${id}.jpg`, width: d.w, height: d.h }), items: d.items.map((i) => ({ ...i, x: i.b[0] + i.b[2] / 2, y: i.b[1] + i.b[3] / 2 })) };
};

const start = async () => {
  const id = (new URLSearchParams(location.search).get('set') ?? '').replace(/[^a-z_-]/g, '') || 'flower';
  const set = MAPS[id] ? await drawMap(MAPS[id]) : await drawPicture(id), { items } = set;
  document.title = set.title;
  if (set.credit) { const [who, licence, page] = set.credit; $('footer span').replaceChildren('Picture: ', el('a', { href: page, target: '_blank', rel: 'noopener', textContent: `${who}, Wikimedia Commons` }), `, ${licence}. Names redrawn.`); }
  const stage = $('#stage'), panel = $('#panel'), full = { w: set.w, h: set.h };
  const pic = svg('svg', { role: 'img', 'aria-label': set.title }), pins = svg('g');
  pic.append(set.back, pins); stage.append(pic);
  let view = { x: 0, y: 0, w: full.w, h: full.h }, mode = 'learn', picked = null, done = new Set(), px = 1;

  // Every name is a plate on a picture, or a dot with a name on a map.
  const plate = (i, group) => {
    const [x, y, w, h, lines] = i.b;
    i.box = svg('rect', { rx: 8, fill: '#fff' }); i.words = svg('text', { 'text-anchor': 'middle', 'font-weight': 600, fill: '#1f2937' });
    group.append(i.box, i.words);
    i.lay = (text, colour, strong) => {
      const words = text.split(' '), rows = [''], most = Math.max(...words.map((word) => word.length), Math.ceil((text.length / lines) * 1.45));
      words.forEach((word) => { const r = rows.length - 1; if (rows[r] && rows[r].length + word.length >= most) rows.push(word); else rows[r] = rows[r] ? `${rows[r]} ${word}` : word; });
      const long = Math.max(...rows.map((r) => r.length)), high = Math.max(Math.max(full.w, full.h) / 64, Math.min(38, (h / lines) * 1.05, Math.max(w * 1.12, 60) / (long * 0.55)));
      const wide = Math.max(w, ...rows.map((r) => r.length * high * 0.55)) + 10, tall = Math.max(h, rows.length * high * 1.12) + 6;
      // A name longer than the printed one grows away from the picture, so it never hides the drawing.
      const mid = x + w / 2, left = mid < full.w / 2 ? x + w + 5 - wide : x - 5, cx = Math.max(wide / 2, Math.min(full.w - wide / 2, (Math.abs(mid - full.w / 2) < full.w * 0.12 ? mid - wide / 2 : left) + wide / 2));
      Object.entries({ x: cx - wide / 2, y: y + h / 2 - tall / 2, width: wide, height: tall, stroke: colour ?? 'none', 'stroke-width': strong ? 5 : 2.5, fill: strong ? '#fff8e1' : '#fff' }).forEach(([k, v]) => i.box.setAttribute(k, v));
      i.words.replaceChildren(...rows.map((r, n) => svg('tspan', { x: cx, y: y + h / 2 + (n - (rows.length - 1) / 2) * high * 1.12 + high * 0.34, 'font-size': high }, r)));
      i.at = [cx, y + h / 2];
    };
  };
  (set.cover ?? []).forEach((c) => { const g = svg('g'); pins.append(g); plate(c, g); c.lay(c.n, null); });
  items.forEach((i, n) => {
    i.no = n + 1; i.g = svg('g', { style: 'cursor:pointer' }); pins.append(i.g);
    if (i.b) plate(i, i.g);
    else { i.dot = svg('circle', { cx: i.x, cy: i.y }); i.words = svg('text', { x: i.x, 'text-anchor': 'middle', 'font-weight': 600, stroke: '#fff', 'paint-order': 'stroke', 'stroke-linejoin': 'round' }); i.touch = svg('circle', { cx: i.x, cy: i.y, fill: 'transparent' }); i.g.append(i.words, i.dot, i.touch); }
  });
  const paint = () => {
    const taken = [];
    items.forEach((i) => {
      const on = picked === i, named = mode === 'learn' || done.has(i), colour = i.bad ? BAD : done.has(i) ? GOOD : BRAND;
      if (i.b) return i.lay(named ? i.n : String(i.no), colour, on);
      i.g.style.display = mode === 'mark' && !done.has(i) && !on ? 'none' : '';
      i.dot.setAttribute('r', (on ? 8 : named ? 5 : 10) * px); i.dot.setAttribute('fill', on ? '#ffb300' : colour); i.dot.setAttribute('stroke', '#fff'); i.dot.setAttribute('stroke-width', 1.5 * px);
      i.touch.setAttribute('r', 17 * px);
      const short = i.n.replace(/ \((?!nuclear|thermal).*\)/, ''), w = short.length * 6.2 * px, box = [i.x - w / 2, i.y - 22 * px, i.x + w / 2, i.y - 7 * px];
      const room = on || !taken.some((t) => box[0] < t[2] && box[2] > t[0] && box[1] < t[3] && box[3] > t[1]);
      i.words.textContent = named ? (room ? short : '') : String(i.no);
      if (named && room) taken.push(box);
      i.words.setAttribute('font-size', 12 * px); i.words.setAttribute('stroke-width', named ? 3 * px : 0); i.words.setAttribute('fill', named ? '#1f2937' : '#fff'); i.words.setAttribute('y', named ? i.y - 10 * px : i.y + 4 * px);
      named ? i.g.append(i.words, i.dot, i.touch) : i.g.append(i.dot, i.words, i.touch);
    });
    if (picked) pins.append(picked.g);
  };

  const setView = () => { pic.setAttribute('viewBox', `${view.x} ${view.y} ${view.w} ${view.h}`); px = 1 / (pic.getScreenCTM()?.a || 1); paint(); };
  const keep = () => { view.x = Math.max(0, Math.min(full.w - view.w, view.x)); view.y = Math.max(0, Math.min(full.h - view.h, view.y)); setView(); };
  const zoom = (k, cx, cy) => { const w = Math.min(full.w, Math.max(full.w / 8, view.w * k)), r = w / view.w; view = { x: cx - (cx - view.x) * r, y: cy - (cy - view.y) * r, w, h: view.h * r }; keep(); };
  new ResizeObserver(setView).observe(stage);
  /** On a small screen the picture moves in on the part being asked. */
  const goTo = (i) => {
    if (stage.clientWidth > 480) return;
    const [x, y] = i.at ?? [i.x, i.y], w = full.w / (set.map === 'world' ? 2.6 : 1.9);
    const aim = set.map ? [x, y] : [x + (full.w / 2 - x) * 0.45, y + (full.h / 2 - y) * 0.3];
    view = { w, h: (w * full.h) / full.w, x: aim[0] - w / 2, y: aim[1] - (w * full.h) / full.w / 2 }; keep();
  };
  const whole = () => { view = { x: 0, y: 0, w: full.w, h: full.h }; setView(); };

  const show = (i) => {
    picked = i; paint();
    panel.replaceChildren(el('h2', { textContent: i ? i.n : set.title }), el('p', { textContent: i ? i.t : set.say }),
      ...(i ? [] : [el('p', { className: 'hint', textContent: 'Tap a name to learn about it. Then try “Name the parts”.'.replace('parts', set.map ? 'places' : 'parts') })]),
      el('div', { className: 'list' }, ...items.map((o) => Object.assign(el('button', { textContent: o.n, onclick: () => show(o) }), { ariaPressed: String(o === i) }))));
    panel.scrollTop = 0;
  };

  let right = 0, tries = 0, waiting = 0, order = [];
  const finish = () => {
    picked = null; whole();
    const missed = items.filter((i) => i.bad);
    panel.replaceChildren(el('h2', { textContent: `You got ${right} of ${items.length} right` }), ...(missed.length ? [el('p', { textContent: `Look again at: ${missed.map((i) => i.n).join(', ')}.` })] : []), el('button', { className: 'btn', textContent: 'Try again', onclick: () => play(mode) }));
    parent.postMessage({ type: 'vacademy:complete', score: right, maxScore: items.length, wrong: items.length - right }, '*');
  };
  const settle = (i, ok) => {
    if (ok && !tries) right += 1; else i.bad = true;
    done.add(i); paint();
    const said = $('#said'); said.className = ok ? 'good' : 'bad'; said.textContent = ok ? `Correct! ${i.t}` : `This is ${i.n}. ${i.t}`;
    panel.querySelectorAll('.list button').forEach((b) => { b.disabled = true; });
    waiting = setTimeout(() => { waiting = 0; ask(); }, ok ? 1500 : 2800);
  };
  const ask = (wanted) => {
    const left = order.filter((i) => !done.has(i));
    if (!left.length) return finish();
    const i = wanted ?? left[0]; tries = 0; picked = mode === 'name' ? i : null;
    const head = [el('p', { className: 'hint', textContent: `${done.size + 1} of ${items.length}` }), el('h2', { textContent: mode === 'name' ? `What is number ${i.no}?` : `Mark on the map: ${i.n}` }), Object.assign(el('p', { id: 'said', textContent: mode === 'name' ? 'Choose the right name.' : 'Tap the place. You can zoom in first.' }), { ariaLive: 'polite' })];
    const pickOne = (b, o) => {
      if (waiting) return;
      if (o === i) return settle(i, true);
      tries += 1; b.disabled = true; b.style.textDecoration = 'line-through';
      $('#said').className = 'bad'; $('#said').textContent = `No, that is not ${o.n}.`;
      if (tries === 2) settle(i, false);
    };
    ask.now = i;
    panel.replaceChildren(...head, ...(mode === 'name' ? [el('div', { className: 'list' }, ...shuffle([i, ...shuffle(items.filter((o) => o !== i)).slice(0, 5)]).map((o) => { const b = el('button', { textContent: o.n }); b.style.border = '1px solid var(--line)'; b.onclick = () => pickOne(b, o); return b; }))] : []));
    panel.scrollTop = 0; paint();
    if (mode === 'name') goTo(i);
  };
  const play = (how) => { clearTimeout(waiting); waiting = 0; mode = how; right = 0; done = new Set(); items.forEach((i) => { i.bad = false; }); order = shuffle(items); whole(); ask(); };
  const learn = () => { clearTimeout(waiting); waiting = 0; mode = 'learn'; done = new Set(); items.forEach((i) => { i.bad = false; }); whole(); show(null); };
  const mark = (p) => {
    const i = ask.now, far = Math.hypot(p.x - i.x, p.y - i.y);
    if (waiting) return;
    if (far <= Math.max(set.near, 16 * px)) { picked = i; return settle(i, true); }
    tries += 1;
    const way = Math.abs(p.x - i.x) > Math.abs(p.y - i.y) ? (p.x < i.x ? 'east' : 'west') : p.y < i.y ? 'south' : 'north';
    $('#said').className = 'bad'; $('#said').textContent = `Not there. Look further ${way}.`;
    if (tries === 3) { picked = i; settle(i, false); }
  };

  const fingers = new Map(); let moved = 0;
  const toPic = (e) => { const p = pic.createSVGPoint(); p.x = e.clientX; p.y = e.clientY; return p.matrixTransform(pic.getScreenCTM().inverse()); };
  pic.addEventListener('pointerdown', (e) => { pic.setPointerCapture(e.pointerId); fingers.set(e.pointerId, e); if (fingers.size === 1) moved = 0; });
  pic.addEventListener('pointermove', (e) => {
    const before = fingers.get(e.pointerId); if (!before) return;
    const s = pic.getScreenCTM().a;
    if (fingers.size === 1) { moved += Math.hypot(e.clientX - before.clientX, e.clientY - before.clientY); view.x -= (e.clientX - before.clientX) / s; view.y -= (e.clientY - before.clientY) / s; keep(); }
    else { const o = [...fingers.values()].find((f) => f.pointerId !== e.pointerId), gap = (f) => Math.hypot(f.clientX - o.clientX, f.clientY - o.clientY) || 1, m = toPic({ clientX: (e.clientX + o.clientX) / 2, clientY: (e.clientY + o.clientY) / 2 }); moved = 99; zoom(gap(before) / gap(e), m.x, m.y); }
    fingers.set(e.pointerId, e);
  });
  const lift = (e) => {
    if (!fingers.delete(e.pointerId) || fingers.size || moved > 8 || e.type === 'pointercancel') return;
    const p = toPic(e);
    if (mode === 'mark') return order.some((i) => !done.has(i)) && mark(p);
    const under = document.elementFromPoint(e.clientX, e.clientY), i = items.filter((o) => o.g.contains(under)).sort((a, b) => Math.hypot(a.x - p.x, a.y - p.y) - Math.hypot(b.x - p.x, b.y - p.y))[0];
    if (mode === 'learn') show(i ?? null); else if (i && !waiting && !done.has(i)) ask(i);
  };
  pic.addEventListener('pointerup', lift); pic.addEventListener('pointercancel', lift);
  pic.addEventListener('wheel', (e) => { e.preventDefault(); const p = toPic(e); zoom(e.deltaY > 0 ? 1.15 : 0.87, p.x, p.y); }, { passive: false });
  $('#in').onclick = () => zoom(0.7, view.x + view.w / 2, view.y + view.h / 2);
  $('#out').onclick = () => zoom(1.4, view.x + view.w / 2, view.y + view.h / 2);

  const name = $('#name'), spot = $('#mark'), off = (b) => b.setAttribute('aria-pressed', 'false');
  name.textContent = set.map ? 'Name the places' : 'Name the parts';
  toggle(name, (on) => { off(spot); on ? play('name') : learn(); });
  if (set.map) toggle(spot, (on) => { off(name); on ? play('mark') : learn(); }); else spot.style.display = 'none';
  learn();
};
fullScreen($('#full'));
start().catch(fail);
