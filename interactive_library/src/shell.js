/** The frame every activity shares: full screen, the side panel, a quiz and progress for the lesson. */
export const $ = (s) => document.querySelector(s);
export const el = (tag, props = {}, ...kids) => {
  const node = Object.assign(document.createElement(tag), props);
  node.append(...kids);
  return node;
};

/**
 * Data files sit next to the page, each packed as a small script (see build.mjs). A lesson's locked-down frame may always
 * load a script, but a plain fetch there needs a CORS header, which our CDN leaves out of copies it kept from other visits.
 */
const loadPacked = (name) => new Promise((done, failed) => {
  const tag = el('script', { src: `${name}.js`, onload: () => (window.PACKED?.[name] === undefined ? failed(new Error(`${name} is empty`)) : done(window.PACKED[name])), onerror: () => failed(new Error(`${name} did not load`)) });
  document.head.append(tag);
});
export const loadJson = loadPacked;
export const loadBytes = async (name) => Uint8Array.from(atob(await loadPacked(name)), (c) => c.charCodeAt(0)).buffer;
export const loadPicture = async (name) => `data:image/jpeg;base64,${await loadPacked(name)}`;

export const toggle = (button, onChange, on = false) => {
  const set = (value) => {
    button.setAttribute('aria-pressed', String(value));
    onChange(value);
  };
  button.setAttribute('aria-pressed', String(on));
  button.addEventListener('click', () => set(button.getAttribute('aria-pressed') !== 'true'));
  return set;
};

export const fullScreen = (button) => {
  const root = document.documentElement;
  if (!document.fullscreenEnabled) return button.remove(); // iPhones have no full screen for pages
  button.addEventListener('click', () =>
    document.fullscreenElement ? document.exitFullscreen() : root.requestFullscreen().catch(() => {})
  );
};

export const fail = (error) => {
  console.error(error);
  $('#stage').replaceChildren(
    el('p', { className: 'fail', textContent: 'This activity could not start. Check the connection and reload. A very old phone or browser may not be able to show 3D.' })
  );
};

/** Finding things by name. ask(item) says what to look for; answer(item) is called by the activity on a tap. */
export const quiz = ({ items, nameOf, panel, onAsk, onEnd, rounds = 8, verb = 'Find' }) => {
  let order = [], at = 0, right = 0, tries = 0, waiting = 0;
  const ask = () => {
    tries = 0;
    onAsk?.(order[at]);
    panel.replaceChildren(
      el('p', { className: 'hint', textContent: `Question ${at + 1} of ${order.length}` }),
      el('h2', { textContent: `${verb}: ${nameOf(order[at])}` }),
      el('p', { id: 'said', textContent: ' ' })
    );
    $('#said').setAttribute('aria-live', 'polite');
  };
  const next = () => {
    at += 1;
    if (at < order.length) return ask();
    panel.replaceChildren(el('h2', { textContent: `You got ${right} of ${order.length} right` }),
      el('button', { className: 'btn', textContent: 'Try again', onclick: start }));
    parent.postMessage({ type: 'vacademy:complete', score: right, maxScore: order.length, wrong: order.length - right }, '*');
    order = [];
  };
  const start = () => {
    clearTimeout(waiting);
    order = [...items].sort(() => Math.random() - 0.5).slice(0, rounds);
    at = right = waiting = 0;
    ask();
  };
  return {
    start,
    stop: () => { clearTimeout(waiting); waiting = 0; order = []; onEnd?.(); },
    get running() { return order.length > 0; },
    /** Returns the item to show as the answer, or null to keep trying. */
    answer(item) {
      if (!order.length || waiting) return null;
      const said = $('#said'), wanted = order[at];
      if (item === wanted) {
        if (!tries) right += 1;
        said.className = 'good'; said.textContent = 'Correct!';
        waiting = setTimeout(() => { waiting = 0; next(); }, 1100);
        return wanted;
      }
      tries += 1;
      said.className = 'bad';
      if (tries < 3) { said.textContent = item ? `That is ${nameOf(item)}. Try again.` : 'Try again.'; return null; }
      said.textContent = 'It is shown now.';
      waiting = setTimeout(() => { waiting = 0; next(); }, 2200);
      return wanted;
    },
  };
};
