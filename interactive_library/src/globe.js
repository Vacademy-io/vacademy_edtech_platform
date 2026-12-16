import { BufferGeometry, Float32BufferAttribute, LineBasicMaterial, LineSegments, Mesh, MeshLambertMaterial, SphereGeometry, SRGBColorSpace, TextureLoader, Vector3 } from 'three';
import { $, el, fail, fullScreen, loadJson, loadPicture, quiz, toggle } from './shell.js';
import { makeScene } from './scene.js';
import { decode, shapeAt } from './topo.js';

const RAD = Math.PI / 180;
const at = (lon, lat, r = 1) => new Vector3(r * Math.cos(lat * RAD) * Math.cos(lon * RAD), r * Math.sin(lat * RAD), -r * Math.cos(lat * RAD) * Math.sin(lon * RAD));
const LINES = [['Equator', 0, 0xd32f2f], ['Tropic of Cancer', 23.44, 0xef6c00], ['Tropic of Capricorn', -23.44, 0xef6c00], ['Arctic Circle', 66.56, 0x0277bd], ['Antarctic Circle', -66.56, 0x0277bd]];
const FOR_QUIZ = ['India', 'China', 'Brazil', 'Australia', 'Russia', 'Canada', 'United States of America', 'Egypt', 'South Africa', 'Japan', 'Argentina', 'Saudi Arabia', 'France', 'Mexico', 'Indonesia', 'Kenya', 'Nigeria', 'Iran', 'Mongolia', 'Pakistan', 'Germany', 'Spain', 'Turkey', 'Sri Lanka', 'Nepal', 'Madagascar', 'Algeria', 'Kazakhstan', 'Peru', 'New Zealand'];

const start = async () => {
  const stage = $('#stage'), panel = $('#panel');
  const world = decode(await loadJson('world.json'), 'countries');
  const { scene, camera, controls, steps, draw, hit, onTap } = makeScene(stage, { distance: 3.2, near: 1.35, far: 5, background: 0x0b1026 });

  const segments = (points, color, opacity = 1) => {
    const g = new BufferGeometry();
    g.setAttribute('position', new Float32BufferAttribute(points, 3));
    return new LineSegments(g, new LineBasicMaterial({ color, transparent: opacity < 1, opacity }));
  };
  const outline = (shapes, r) => shapes.flatMap((s) => s.polygons.flat().flatMap((ring) =>
    ring.slice(1).flatMap((p, i) => [...at(ring[i][0], ring[i][1], r).toArray(), ...at(p[0], p[1], r).toArray()])));
  const circle = (lat) => Array.from({ length: 180 }, (_, i) => [...at(i * 2, lat, 1.003).toArray(), ...at(i * 2 + 2, lat, 1.003).toArray()]).flat();
  const meridian = (lon) => Array.from({ length: 90 }, (_, i) => [...at(lon, i * 2 - 90, 1.002).toArray(), ...at(lon, i * 2 - 88, 1.002).toArray()]).flat();

  const earth = new Mesh(new SphereGeometry(1, 96, 64), new MeshLambertMaterial({ color: 0x9fb4d8 }));
  scene.add(earth);
  new TextureLoader().load(await loadPicture('earth.jpg'), (map) => {
    map.colorSpace = SRGBColorSpace; map.anisotropy = 8;
    earth.material = new MeshLambertMaterial({ map });
    draw();
  });
  const borders = segments(outline(world, 1.002), 0xffffff, 0.55);
  scene.add(borders);
  const grid = LINES.map(([, lat, color]) => segments(circle(lat), color));
  const net = segments([...[-60, -30, 30, 60].flatMap(circle), ...Array.from({ length: 24 }, (_, i) => meridian(i * 15)).flat()], 0xffffff, 0.3);
  const greenwich = segments(meridian(0), 0x2e7d32);
  const lineParts = [...grid, net, greenwich];
  lineParts.forEach((l) => { l.visible = false; scene.add(l); });

  let picked = null, mark = null, spin = !matchMedia('(prefers-reduced-motion: reduce)').matches, flight = null;
  const lookAt = (lon, lat) => { flight = { from: camera.position.clone(), to: at(lon, lat).multiplyScalar(camera.position.length()), t: 0 }; };
  const highlight = (c) => {
    if (mark) { scene.remove(mark); mark.geometry.dispose(); mark = null; }
    picked = c;
    if (c) { mark = new Mesh(); mark = segments([1.003, 1.004, 1.005, 1.006].flatMap((r) => outline([c], r)), 0xffd600); scene.add(mark); }
    draw();
  };
  const show = (c) => {
    highlight(c);
    if (!c) return intro();
    const facts = el('dl');
    const fact = (k, v) => v && facts.append(el('dt', { textContent: k }), el('dd', { textContent: v }));
    fact('Capital', c.c); fact('Continent', c.k.includes('(') ? '' : c.k);
    fact('People', c.p > 1e6 ? `about ${(c.p / 1e6).toLocaleString('en-IN', { maximumFractionDigits: c.p > 1e8 ? 0 : 1 })} million` : '');
    panel.replaceChildren(el('h2', { textContent: c.n }), facts, ...(c.p > 1e6 ? [el('p', { className: 'hint', textContent: 'Number of people: 2019 estimate.' })] : []));
  };
  const intro = () => panel.replaceChildren(el('h2', { textContent: 'The Earth' }),
    el('p', { textContent: 'Turn the globe with one finger or the mouse. Pinch or scroll to zoom. Tap a country to see its capital.' }));
  const explainLines = () => panel.replaceChildren(el('h2', { textContent: 'Latitude and longitude' }),
    el('p', { textContent: 'Lines of latitude run east to west. Lines of longitude run from pole to pole.' }),
    el('div', { className: 'list' }, ...[...LINES, ['Prime Meridian (0° longitude)', null, 0x2e7d32]].map(([name, lat, color]) =>
      el('button', { onclick: () => lat === null ? lookAt(0, 20) : lookAt(78, lat) },
        Object.assign(el('span', { className: 'dot' }), { style: `background:#${color.toString(16).padStart(6, '0')}` }),
        `${name}${lat ? ` (${Math.abs(lat)}° ${lat > 0 ? 'N' : 'S'})` : ''}`))));

  const game = quiz({ items: FOR_QUIZ.map((n) => world.find((c) => c.n === n)).filter(Boolean), nameOf: (c) => c.n, panel, onAsk: () => highlight(null), onEnd: () => show(null) });
  onTap((event) => {
    const spot = hit(event, [earth]);
    if (!spot) return;
    const { x, y, z } = spot.point.normalize();
    const c = shapeAt(world, Math.atan2(-z, x) / RAD, Math.asin(y) / RAD);
    if (!game.running) return show(c);
    const answer = game.answer(c);
    if (answer) { highlight(answer); if (answer !== c) lookAt(answer.x, answer.y); }
  });
  stage.addEventListener('pointerdown', () => { spin = false; flight = null; });

  camera.position.copy(at(79, 20, 3.2));
  let last = 0;
  steps.add((time) => {
    const gap = Math.min(50, time - last); last = time;
    if (flight) {
      flight.t = Math.min(1, flight.t + gap / 900);
      const k = flight.t * flight.t * (3 - 2 * flight.t), far = flight.to.length();
      camera.position.copy(flight.from).lerp(flight.to, k).setLength(far);
      if (flight.t === 1) flight = null;
      return true;
    }
    controls.autoRotate = spin; controls.autoRotateSpeed = 0.5;
    return spin;
  });

  const names = $('#names');
  world.filter((c) => c.c).sort((a, b) => a.n.localeCompare(b.n)).forEach((c) => names.append(el('option', { value: c.n })));
  $('#find').addEventListener('change', (e) => {
    const c = world.find((w) => w.n.toLowerCase() === e.target.value.trim().toLowerCase());
    if (c) { spin = false; show(c); lookAt(c.x, c.y); e.target.value = ''; e.target.blur(); }
  });
  toggle($('#lines'), (on) => { lineParts.forEach((l) => { l.visible = on; }); if (!game.running) (on ? explainLines : intro)(); draw(); });
  toggle($('#quiz'), (on) => { spin = false; $('#find').disabled = on; on ? game.start() : game.stop(); });
  intro();
};
fullScreen($('#full'));
start().catch(fail);
