/**
 * micro:bit pages. The board is the MicroPython simulator of the Micro:bit Educational Foundation (MIT), used unchanged. It normally lives in a frame
 * of its own and talks to its parent by messages; here it runs in this page, so it gets a stand-in for that parent.
 */
(function () {
  var T = window.TASK, $id = function (i) { return document.getElementById(i); }, lesson = window.parent, host = { postMessage: heard };
  var state = {}, seen = {}, done = false, running = false, board, ticks = [], begun = 0, out = '', patterns = {}, kinds = {}, lights = '', dim = false, editor;
  var IMG = window.MB_IMAGES;
  try { navigator.serviceWorker.getRegistration = function () { return Promise.resolve(); }; } catch (e) { /* the stand-in of helper.js is not in use */ }
  window.parent = host; // may be replaced by design (HTML standard, [Replaceable])
  function tell(m) { var e = new MessageEvent('message', { data: m }); Object.defineProperty(e, 'source', { value: host }); window.dispatchEvent(e); }
  window.mbSet = function (id, value) { tell({ kind: 'set_value', id: id, value: value }); note(id, value); };

  // ---- top strip and checklist
  $id('title').textContent = document.title = T.title; $id('goal').textContent = T.goal;
  if (T.hint) { $id('tip').textContent = 'Hint: ' + T.hint; $id('help').onclick = function () { this.setAttribute('aria-expanded', $id('lesson').classList.toggle('open')); editor.resize(); }; } else $id('help').remove();
  T.steps.forEach(function (s) { var li = document.createElement('li'); li.textContent = s.say; $id('steps').appendChild(li); }); if (!T.steps.length) $id('steps').remove();
  function paint() { [].forEach.call($id('steps') ? $id('steps').children : [], function (li, i) { li.className = ticks[i] ? 'ok' : ''; li.setAttribute('aria-label', li.textContent + (ticks[i] ? ': done' : ': not yet')); }); }

  // ---- what the board does
  function heard(m) {
    if (m.kind === 'ready') { state = {}; for (var k in m.state) state[k] = m.state[k]; controls(); ready(); }
    if (m.kind === 'state_change') for (var c in m.change) { state[c] = m.change[c]; note(c, m.change[c].value); show(c); }
    if (m.kind === 'request_flash') flash();
    if (m.kind === 'serial_output') print(m.data);
    if (m.kind === 'internal_error') { console.error(m.error); begun = 0; setGo(false); $id('note').textContent = 'The board stopped. Change the last thing you wrote and run it again.'; $id('note').className = 'bad'; }
  }
  function note(id, v) { if (v === undefined) return; seen[id + '=' + v] = Date.now(); check(); }
  function print(s) {
    out += s.replace(/\r/g, ''); var plain = out.replace(/MicroPython [^\n]*(\n[^]*?(>>> |$)|$)/g, '').replace(/>>> $/, ''); $id('out').textContent = plain.slice(-4000); $id('out').hidden = !plain.trim(); $id('out').scrollTop = 1e6;
    if (/Traceback/.test(out) && /\n\w*(Error|Interrupt|Exception)[^\n]*\n/.test(out)) { var line = /[^]*line (\d+)/.exec(out), what = /\n(\w*(?:Error|Exception)[^\n]*)\n/.exec(out); if (line && what) { mark(+line[1], what[1]); setGo(false); } }
    else if (/>>> $/.test(out)) setGo(false); // the program has come to its end
    check();
  }
  function mark(line, what) { editor.session.setAnnotations([{ row: line - 1, column: 0, text: what, type: 'error' }]); $id('note').textContent = 'Line ' + line + ': ' + what; $id('note').className = 'bad'; }

  // ---- checks
  var hit = function (cond, f) { for (var k in cond) if (!f(k, cond[k])) return false; return true; }, inside = function (v, r) { return Array.isArray(r) ? v >= r[0] && v <= r[1] : v === r; };
  function holds(s) {
    var code = editor.getValue().replace(/^\s*#.*$/gm, '');
    if (s.code && !new RegExp(s.code).test(code)) return false;
    if (s.secs && Date.now() - begun < s.secs * 1000) return false;
    if (s.out && !new RegExp(s.out).test($id('out').textContent)) return false;
    if (s.frames && Object.keys(patterns).length < s.frames) return false;
    if (s.dim && !dim) return false;
    if (s.when && !hit(s.when, function (k, r) { return state[k] && inside(state[k].value, r); })) return false;
    if (s.after && !hit(s.after, function (k, v) { return Date.now() - (seen[k + '=' + v] || 0) < 2000; })) return false;
    if (s.show && lights !== IMG[s.show]) return false;
    if (s.lights && lights !== s.lights) return false;
    if (s.leftmost !== undefined && !(lights[s.leftmost * 5] === '1' || lights[s.leftmost * 5 + 1] === '1')) return false;
    if (s.rightmost !== undefined && !(lights[s.rightmost * 5 + 4] === '1' || lights[s.rightmost * 5 + 3] === '1')) return false;
    if (s.digit) { var d = IMG.digits.indexOf(lights); if (d < s.digit[0] || d > s.digit[1]) return false; if (s.kinds) { kinds[d] = 1; if (Object.keys(kinds).length < s.kinds) return false; } }
    return true;
  }
  function check() {
    if (!begun || !T.steps.length) return;
    for (var i = 0; i < T.steps.length; i++) if (!ticks[i] && (!T.inOrder || i === 0 || ticks[i - 1]) && holds(T.steps[i])) { ticks[i] = true; paint(); }
    if (!done && T.steps.every(function (s, i) { return ticks[i]; })) { done = true; $id('note').textContent = 'Well done! Everything works.'; $id('note').className = 'good'; lesson.postMessage({ type: 'vacademy:complete', score: 1, maxScore: 1, wrong: 0 }, '*'); }
  }
  function look() {
    if (board && begun) { var l = board.leds, s = '', b; for (var y = 0; y < 5; y++) for (var x = 0; x < 5; x++) { b = l[x * 5 + y].style; var on = b.display !== 'none' && +b.opacity > 0; s += on ? '1' : '0'; if (on && +b.opacity < 1) dim = true; } if (s !== lights) { lights = s; patterns[s] = 1; } check(); }
  }
  setInterval(look, 30);

  // ---- running
  function setGo(on) { running = on; $id('go').textContent = on ? '■ Stop' : '▶ Run'; $id('go').classList.toggle('on', on); }
  function flash() {
    out = ''; $id('out').textContent = ''; $id('out').hidden = true; $id('note').textContent = ''; $id('note').className = ''; editor.session.clearAnnotations(); patterns = {}; kinds = {}; seen = {}; dim = false; lights = '';
    if (!T.keep) ticks = []; if (done) { done = false; ticks = []; } paint(); begun = Date.now(); setGo(true);
    tell({ kind: 'flash', filesystem: { 'main.py': new TextEncoder().encode(editor.getValue()) } });
  }
  $id('go').onclick = function () { if (running) { tell({ kind: 'stop' }); setGo(false); begun = 0; } else { if (innerWidth < 820) tab('board'); document.querySelector('.play-button').click(); } };
  $id('again').onclick = function () { tell({ kind: 'stop' }); setGo(false); begun = 0; ticks = []; paint(); $id('note').textContent = ''; editor.setValue(T.start, -1); tab('code'); };
  function tab(n) { document.body.setAttribute('data-tab', n); $id('tabCode').setAttribute('aria-selected', n === 'code'); $id('tabBoard').setAttribute('aria-selected', n === 'board'); editor.resize(); }
  $id('tabCode').onclick = function () { tab('code'); }; $id('tabBoard').onclick = function () { tab('board'); };

  // ---- sliders and buttons for the world around the board
  var NAME = { temperature: 'Temperature', lightLevel: 'Light', soundLevel: 'Noise', accelerometerX: 'Tilt left and right', accelerometerY: 'Tilt forward and back', compassHeading: 'Compass direction' }, UNIT = { temperature: ' °C', compassHeading: '°' };
  function controls() {
    (T.sensors || []).forEach(function (id) {
      var s = state[id], l = document.createElement('label'), r = document.createElement('input'), o = document.createElement('output'); l.appendChild(document.createTextNode(NAME[id]));
      var tilt = /^accel/.test(id); r.type = 'range'; r.id = 's-' + id; r.min = tilt ? -1000 : id === 'temperature' ? -5 : s.min; r.max = tilt ? 1000 : id === 'compassHeading' ? 359 : s.max; r.value = s.value;
      r.oninput = function () { window.mbSet(id, +r.value); o.textContent = r.value + (UNIT[id] || ''); }; o.textContent = s.value + (UNIT[id] || ''); l.appendChild(r); l.appendChild(o); $id('world').appendChild(l);
    });
    (T.gestures || []).forEach(function (g) { button(g === 'shake' ? 'Shake the board' : 'Turn it face down', function () { window.mbSet('gesture', g); setTimeout(function () { window.mbSet('gesture', 'none'); }, 250); }); });
    if ((T.keys || []).indexOf('both') >= 0) button('Press A and B together', function () { window.mbSet('buttonA', 1); window.mbSet('buttonB', 1); setTimeout(function () { window.mbSet('buttonA', 0); window.mbSet('buttonB', 0); }, 300); });
  }
  function button(t, f) { var b = document.createElement('button'); b.textContent = t; b.onclick = f; $id('world').appendChild(b); }
  function show(id) { var r = $id('s-' + id); if (r && document.activeElement !== r && state[id].value !== undefined) { r.value = state[id].value; r.nextSibling.textContent = state[id].value + (UNIT[id] || ''); } }

  // ---- start
  function ready() {
    setTimeout(function () { $id('starting').remove(); tab('code'); window.ROBOT_READY = true; }, 100);
  }
  ace.config.set('basePath', 'ace'); editor = ace.edit('code', { mode: 'ace/mode/python', fontSize: 15, showPrintMargin: false, tabSize: 4, useSoftTabs: true, wrap: true, value: T.start, scrollPastEnd: .3 });
  editor.commands.removeCommand('find'); editor.textInput.getElement().setAttribute('aria-label', 'Your program');
  window.MB = { set: function (c) { editor.setValue(c, -1); }, ticks: function () { return ticks; } };
  window.mbStarted = function () { var svg = document.querySelector('body > svg'); $id('board').appendChild(svg); board = { leds: svg.querySelector('#LEDsOn').querySelectorAll('use') }; };
  var s = document.createElement('script'); s.src = 'build/simulator.js'; s.onload = window.mbStarted; s.onerror = function () { $id('starting').textContent = 'The board could not load. Check the connection and try again.'; }; document.body.appendChild(s);
})();
