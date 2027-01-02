import { $, el, fail, fullScreen, loadJson, quiz } from './shell.js';

const KIND = { 'Alkali metal': '#ffcdd2', 'Alkaline earth metal': '#ffe0b2', 'Transition metal': '#fff3c4', 'Post-transition metal': '#cfd8dc', Metalloid: '#c8e6c9', Nonmetal: '#bbdefb', Halogen: '#b2ebf2', 'Noble gas': '#e1bee7', Lanthanide: '#f8bbd0', Actinide: '#d7ccc8' };
const STATE = { Solid: '#d7ccc8', Liquid: '#90caf9', Gas: '#ffe082', 'Not known': '#eceff1' };
const BLOCK = { 's-block': '#ffccbc', 'p-block': '#c5e1a5', 'd-block': '#b3e5fc', 'f-block': '#e1bee7' };
const shade = (v, lo, hi) => (v == null ? '#eceff1' : `hsl(231 70% ${92 - 42 * Math.max(0, Math.min(1, (v - lo) / (hi - lo)))}%)`);
const VIEWS = {
  kind: ['Type of element', (e) => KIND[e.kind], KIND], state: ['State at room temperature', (e) => STATE[e.state], STATE], block: ['Block', (e) => BLOCK[e.block], BLOCK],
  en: ['Trend: electronegativity', (e) => shade(e.en, 0.7, 4), 'Darker means the atom pulls shared electrons more strongly. It grows to the right and upwards.'],
  ion: ['Trend: ionisation energy', (e) => shade(e.ion, 3.8, 20), 'Darker means it is harder to remove an electron. It grows to the right and upwards.'],
};
const SVG = 'http://www.w3.org/2000/svg';
const atom = (shells) => {
  const s = document.createElementNS(SVG, 'svg'); s.setAttribute('viewBox', '-60 -60 120 120'); s.style.cssText = 'width:150px;height:150px;display:block;margin:4px auto 10px';
  s.setAttribute('role', 'img'); s.setAttribute('aria-label', `Electrons in each shell: ${shells.join(', ')}`);
  const c = (r, a) => { const n = document.createElementNS(SVG, 'circle'); n.setAttribute('r', r); Object.entries(a).forEach(([k, v]) => n.setAttribute(k, v)); s.append(n); };
  c(6, { fill: '#e53935' });
  shells.forEach((n, i) => { const r = 12 + ((i + 1) * 44) / shells.length; c(r, { fill: 'none', stroke: '#b0bec5', 'stroke-width': 0.8 }); for (let k = 0; k < n; k += 1) { const a = (k / n) * 2 * Math.PI - Math.PI / 2; c(n > 18 ? 1.5 : 2.4, { cx: Math.cos(a) * r, cy: Math.sin(a) * r, fill: '#3949ab' }); } });
  return s;
};
const start = async () => {
  const all = await loadJson('elements.json'), stage = $('#stage'), panel = $('#panel');
  const grid = el('div', { className: 'elements' }); stage.append(grid);
  let view = 'kind';
  all.forEach((e) => {
    e.node = el('button', { onclick: () => tap(e), title: e.name }, el('small', { textContent: e.z }), el('b', { textContent: e.sym }), el('span', { textContent: e.name }));
    e.node.style.gridColumn = e.col; e.node.style.gridRow = e.row; grid.append(e.node);
  });
  [['57–71', 6], ['89–103', 7]].forEach(([t, row]) => { const n = el('i', { textContent: t }); n.style.gridColumn = 3; n.style.gridRow = row; grid.append(n); });
  const key = el('div', { className: 'key' }); grid.append(key);
  const paint = () => {
    all.forEach((e) => { e.node.style.background = VIEWS[view][1](e) ?? '#eceff1'; });
    const k = VIEWS[view][2];
    key.replaceChildren(...(typeof k === 'string' ? [k] : Object.entries(k).filter(([n]) => view !== 'state' || all.some((e) => e.state === n)).map(([n, c]) => el('span', {}, Object.assign(el('span', { className: 'dot' }), { style: `background:${c}` }), n))));
  };
  const mark = (e) => all.forEach((o) => o.node.setAttribute('aria-pressed', String(o === e)));
  const show = (e) => {
    mark(e);
    if (!e) return panel.replaceChildren(el('h2', { textContent: 'The periodic table' }), el('p', { textContent: '118 elements in order of atomic number. Elements in one column (group) behave alike. Each row is a period.' }), el('p', { className: 'hint', textContent: 'Tap an element. Change the colours above to see patterns.' }));
    const row = (k, v) => (v == null || v === '' ? [] : [el('dt', { textContent: k }), el('dd', { textContent: v })]);
    panel.replaceChildren(el('h2', { textContent: `${e.name} (${e.sym})` }), atom(e.shells), el('dl', {}, ...row('Atomic number', e.z), ...row('Atomic mass', e.mass), ...row('Type', e.kind), ...row('Group', e.group), ...row('Period', e.period), ...row('Block', e.block), ...row('Shells', e.shells.join(', ')), ...row('Configuration', e.conf), ...row('Oxidation states', e.ox), ...row('State', e.state), ...row('Melts at', e.melt), ...row('Boils at', e.boil), ...row('Electronegativity', e.en), ...row('Discovered', e.year)));
    panel.scrollTop = 0;
  };
  const common = all.filter((e) => e.z <= 36 || [47, 50, 53, 54, 55, 56, 78, 79, 80, 82, 86, 88, 92].includes(e.z));
  const game = quiz({ items: common, nameOf: (e) => e.name, panel, rounds: 10, onAsk: () => mark(null), onEnd: () => { grid.classList.remove('hush'); show(null); } });
  const tap = (e) => { if (!game.running) return show(e); const a = game.answer(e); if (a) mark(a); };
  Object.entries(VIEWS).forEach(([id, [name]]) => $('#view').append(el('option', { value: id, textContent: name })));
  $('#view').addEventListener('change', (e) => { view = e.target.value; paint(); });
  const test = $('#quiz');
  test.setAttribute('aria-pressed', 'false');
  test.onclick = () => { const on = test.getAttribute('aria-pressed') !== 'true'; test.setAttribute('aria-pressed', String(on)); grid.classList.toggle('hush', on); on ? game.start() : game.stop(); };
  paint(); show(null);
};
fullScreen($('#full'));
start().catch(fail);
