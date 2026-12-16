/**
 * Put first into every page of a Virtual Labs simulation. A lesson's locked-down frame has no storage, no pop-up messages,
 * no forms, and may not read data files; the simulations were written for an ordinary page. This gives them stand-ins.
 */
(function () {
  if (window.VL) return;
  var VL = window.VL = { files: {}, waiting: {} };
  var say = function (type, more) { try { parent.postMessage(Object.assign({ type: type }, more), '*'); } catch (e) { /* not in a lesson */ } };

  // storage that lasts as long as the page
  function store() {
    var kept = {}, api = { getItem: function (k) { return Object.prototype.hasOwnProperty.call(kept, k) ? kept[k] : null; }, setItem: function (k, v) { kept[k] = String(v); }, removeItem: function (k) { delete kept[k]; }, clear: function () { kept = {}; }, key: function (i) { return Object.keys(kept)[i] || null; } };
    return new Proxy(api, { get: function (t, k) { return k === 'length' ? Object.keys(kept).length : k in t ? t[k] : kept[k]; }, set: function (t, k, v) { kept[k] = String(v); return true; }, deleteProperty: function (t, k) { delete kept[k]; return true; } });
  }
  ['localStorage', 'sessionStorage'].forEach(function (name) { try { window[name].length; } catch (e) { Object.defineProperty(window, name, { value: store(), configurable: true }); } });
  try { document.cookie; } catch (e) { Object.defineProperty(document, 'cookie', { get: function () { return ''; }, set: function () {}, configurable: true }); }

  var never = new Promise(function () {});
  [['serviceWorker', { register: function () { return never; }, getRegistrations: function () { return Promise.resolve([]); }, ready: never, addEventListener: function () {} }], ['clipboard', { writeText: function () { return Promise.resolve(); }, readText: function () { return Promise.resolve(''); } }]].forEach(function (p) { try { Object.defineProperty(navigator, p[0], { value: p[1], configurable: true }); } catch (e) { /* keep the browser's own */ } });

  // messages: shown on the page, one after another
  var queue = [], box = null;
  function showNext() {
    if (box || !queue.length) return;
    if (!document.body) return void document.addEventListener('DOMContentLoaded', showNext, { once: true });
    box = document.createElement('div');
    box.setAttribute('role', 'alertdialog'); box.setAttribute('aria-modal', 'true');
    box.style.cssText = 'all:initial;position:fixed;inset:0;z-index:2147483647;background:rgba(17,24,39,.45);display:flex;align-items:flex-start;justify-content:center;padding:16px;box-sizing:border-box';
    var card = document.createElement('div'), text = document.createElement('div'), ok = document.createElement('button');
    card.style.cssText = 'background:#fff;color:#1f2937;font:16px/1.5 system-ui,sans-serif;border-radius:12px;padding:18px 20px;max-width:460px;margin-top:8vh;box-shadow:0 12px 40px rgba(0,0,0,.3);display:flex;flex-direction:column;gap:14px';
    text.style.cssText = 'white-space:pre-wrap;max-height:50vh;overflow:auto'; text.textContent = queue.shift();
    ok.type = 'button'; ok.textContent = 'OK'; ok.style.cssText = 'align-self:flex-end;font:600 16px system-ui,sans-serif;background:#3949ab;color:#fff;border:0;border-radius:8px;min-height:40px;padding:6px 22px;cursor:pointer';
    ok.onclick = function (e) { e.stopPropagation(); box.remove(); box = null; showNext(); };
    ['mousedown', 'mouseup', 'click', 'touchstart', 'touchend', 'keydown', 'keyup', 'pointerdown', 'pointerup'].forEach(function (t) { box.addEventListener(t, function (e) { e.stopPropagation(); }); });
    card.append(text, ok); box.append(card); document.body.append(box); ok.focus();
  }
  window.alert = function (m) { m = m === undefined ? '' : String(m); if (queue.length < 5 && queue[queue.length - 1] !== m) queue.push(m); showNext(); };
  window.confirm = function () { return true; };
  window.prompt = function (m, d) { return d === undefined ? null : String(d); };
  window.print = function () {};

  // forms: run the page's own submit code, never leave the page
  function submit(form, by) {
    var e = new Event('submit', { bubbles: true, cancelable: true }); try { Object.defineProperty(e, 'submitter', { value: by || null }); } catch (x) { /* fine without */ }
    form.dispatchEvent(e);
  }
  document.addEventListener('click', function (e) {
    var b = e.target && e.target.closest && e.target.closest('button,input[type=submit],input[type=image]');
    if (!b || !b.form || e.defaultPrevented || b.type === 'button' || b.type === 'reset' || (b.tagName === 'INPUT' && !/submit|image/.test(b.type))) return;
    e.preventDefault(); if (b.form.noValidate || b.formNoValidate || b.form.reportValidity()) submit(b.form, b);
  });
  document.addEventListener('keydown', function (e) { var t = e.target; if (e.key === 'Enter' && !e.defaultPrevented && t && t.tagName === 'INPUT' && t.form && !/button|submit|checkbox|radio|reset/.test(t.type)) { e.preventDefault(); var b = t.form.querySelector('button:not([type=button]):not([type=reset]),input[type=submit]'); if (b) b.click(); else submit(t.form); } });

  // data files: kept as small scripts beside the original (<file>.vl.js)
  VL.put = function (b64) { var src = document.currentScript.src; VL.files[src] = b64; };
  function bytes(b64) { var s = atob(b64), n = s.length, a = new Uint8Array(n); while (n--) a[n] = s.charCodeAt(n); return a; }
  var TYPES = { json: 'application/json', csv: 'text/csv', txt: 'text/plain', html: 'text/html', svg: 'image/svg+xml', png: 'image/png', jpg: 'image/jpeg', jpeg: 'image/jpeg', gif: 'image/gif', webp: 'image/webp', mp3: 'audio/mpeg', wav: 'audio/wav', ogg: 'audio/ogg', wasm: 'application/wasm', xml: 'text/xml', js: 'text/javascript', css: 'text/css' };
  VL.type = function (u) { return TYPES[(/\.([a-z0-9]+)$/i.exec(u) || [0, ''])[1].toLowerCase()] || 'application/octet-stream'; };
  function ours(u) { try { u = new URL(u, document.baseURI); } catch (e) { return null; } if (!/^https?:$/.test(u.protocol) || u.host !== new URL(document.baseURI).host) return null; u.search = u.hash = ''; return u.href; }
  VL.load = function (u) {
    var at = u + '.vl.js';
    if (VL.files[at] !== undefined) return Promise.resolve(VL.files[at]);
    return VL.waiting[at] || (VL.waiting[at] = new Promise(function (done, no) {
      var s = document.createElement('script'); s.src = at;
      s.onload = function () { s.remove(); VL.files[at] === undefined ? no(new TypeError('empty ' + u)) : done(VL.files[at]); }; s.onerror = function () { s.remove(); no(new TypeError('no data file ' + u)); };
      (document.head || document.documentElement).append(s);
    }));
  };
  var realFetch = window.fetch;
  window.fetch = function (what, how) {
    var u = ours(typeof what === 'string' ? what : what && what.url || String(what));
    if (!u) return realFetch.apply(window, arguments);
    return VL.load(u).then(function (b) { return new Response(bytes(b), { status: 200, headers: { 'Content-Type': VL.type(u) } }); });
  };
  var XO = XMLHttpRequest.prototype.open, XS = XMLHttpRequest.prototype.send;
  XMLHttpRequest.prototype.open = function (m, u, a) { this._vl = ours(u); this._now = a === false; this._how = a; return XO.apply(this, this._vl ? [m, 'data:,', true] : arguments); };
  XMLHttpRequest.prototype.send = function (body) {
    var x = this, u = x._vl; if (!u) return XS.call(x, body);
    var tell = function (ready, name, n) { if (ready) x.dispatchEvent(new Event('readystatechange')); if (name) x.dispatchEvent(new ProgressEvent(name, { lengthComputable: !!n, loaded: n || 0, total: n || 0 })); };
    var set = function (k, v) { Object.defineProperty(x, k, { value: v, configurable: true }); };
    var give = function (b) {
      var raw = bytes(b), text = null, t = x.responseType, asText = function () { return text === null ? (text = new TextDecoder().decode(raw)) : text; };
      set('readyState', 4); set('status', 200); set('statusText', 'OK'); set('responseURL', u);
      set('getResponseHeader', function (h) { return /content-type/i.test(h) ? VL.type(u) : /content-length/i.test(h) ? String(raw.length) : null; }); set('getAllResponseHeaders', function () { return 'content-type: ' + VL.type(u) + '\r\n'; });
      set('response', t === 'arraybuffer' ? raw.buffer : t === 'blob' ? new Blob([raw], { type: VL.type(u) }) : t === 'json' ? JSON.parse(asText()) : t === 'document' ? new DOMParser().parseFromString(asText(), 'text/html') : asText());
      if (!t || t === 'text') { set('responseText', asText()); if (/xml|svg/.test(VL.type(u))) set('responseXML', new DOMParser().parseFromString(asText(), 'text/xml')); }
      tell(1, 'progress', raw.length); tell(0, 'load', raw.length); tell(0, 'loadend', raw.length);
    };
    if (x._now) { if (VL.files[u + '.vl.js'] !== undefined) return give(VL.files[u + '.vl.js']); set('readyState', 4); set('status', 404); set('responseText', ''); return void console.warn('not at hand: ' + u); }
    VL.load(u).then(give).catch(function (e) { if (x.readyState === 4) { setTimeout(function () { throw e; }); return; } set('readyState', 4); set('status', 404); set('responseText', ''); set('response', null); tell(1, 'error'); tell(0, 'loadend'); });
  };
  // a background worker may only start from inside the page; from there it loads its own file
  var RealWorker = window.Worker;
  if (RealWorker) window.Worker = function (u, o) {
    var at = ours(u); if (!at || /^blob:/.test(u)) return new RealWorker(u, o);
    return new RealWorker(URL.createObjectURL(new Blob(['importScripts(' + JSON.stringify(at) + ')'], { type: 'text/javascript' })));
  };
  // "crossorigin" makes the browser ask for a permission our store does not always send
  [HTMLLinkElement, HTMLScriptElement].forEach(function (T) { Object.defineProperty(T.prototype, 'crossOrigin', { get: function () { return null; }, set: function () {}, configurable: true }); });
  var put = Node.prototype.appendChild;
  Node.prototype.appendChild = function (n) { if (n && n.tagName === 'LINK') { n.removeAttribute('crossorigin'); if (n.rel === 'modulepreload') { setTimeout(function () { n.dispatchEvent(new Event('load')); }, 0); return n; } } return put.call(this, n); };
  if (Element.prototype.requestFullscreen) { var big = Element.prototype.requestFullscreen; Element.prototype.requestFullscreen = function (o) { return big.call(this, o).catch(function () {}); }; }
  // pictures that a 3D scene or a drawing reads back must come from the page itself, not from a file
  if (window.VL_PIXELS) {
    var img = Object.getOwnPropertyDescriptor(HTMLImageElement.prototype, 'src');
    Object.defineProperty(HTMLImageElement.prototype, 'src', { configurable: true, enumerable: true, get: function () { return this._src || img.get.call(this); }, set: function (v) {
      var me = this, u = /^(data|blob):/.test(v) ? null : ours(v); if (!u) { delete me._src; return img.set.call(me, v); }
      me._src = u; VL.load(u).then(function (b) { if (me._src === u) img.set.call(me, 'data:' + VL.type(u) + ';base64,' + b); }, function () { if (me._src === u) { me.removeAttribute('crossorigin'); img.set.call(me, v); } });
    } });
  }

  // old MathJax calls, answered by the newer version we carry
  VL.oldMathJax = function () {
    var M = window.MathJax = window.MathJax || {}, done = false, later = [];
    var set = function () { if (!done) return new Promise(function (r) { later.push(r); }).then(set); return window.MathJax.typesetPromise ? window.MathJax.typesetPromise().catch(function () {}) : Promise.resolve(); };
    if (!M.tex) M.tex = { inlineMath: [['$', '$'], ['\\(', '\\)']], displayMath: [['$$', '$$'], ['\\[', '\\]']], processEscapes: true };
    var run = function (a) { if (typeof a === 'function') return a(); if (a && a[0] === 'Typeset') return set().then(function () { a.slice(2).forEach(function (f) { if (typeof f === 'function') f(); }); }); if (a && typeof a[0] === 'function') return a[0].apply(a[1], a.slice(2)); };
    var hub = { Config: function () {}, Configured: function () {}, Queue: function () { [].slice.call(arguments).reduce(function (p, a) { return p.then(function () { return run(a); }); }, Promise.resolve()); }, Typeset: set, Register: { StartupHook: function () {}, MessageHook: function () {} }, getAllJax: function () { return []; }, processSectionDelay: 0 };
    M.startup = Object.assign({}, M.startup, { ready: function () { var J = window.MathJax; J.startup.defaultReady(); J.Hub = hub; J.startup.promise.then(function () { done = true; later.forEach(function (f) { f(); }); }); } });
    M.Hub = hub;
  };

  // tell the lesson page how wide this simulation wants to be
  function size() { var d = document.documentElement, b = document.body; say('vacademy:vlab', { wide: Math.max(d.scrollWidth, b ? b.scrollWidth : 0), now: window.innerWidth }); }
  window.addEventListener('load', function () { [50, 800, 2500].forEach(function (t) { setTimeout(size, t); }); });
  window.addEventListener('message', function (e) { if (e.data === 'vacademy:vlab?') size(); });
})();
