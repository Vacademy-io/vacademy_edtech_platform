/** Shows one Virtual Labs experiment: texts, quizzes and the simulation, which stays open while the reader moves about. */
(function () {
  var S = window.LAB.steps, $ = function (id) { return document.getElementById(id); }, text = $('text'), stage = $('stage'), main = document.querySelector('main'), at = 0, seen = {}, frames = {}, fit = true, guided = false;
  var firstSim = S.findIndex(function (s) { return s.kind === 'sim'; }), plan = S.find(function (s) { return s.html && /procedure|steps|instruction/i.test(s.title); });
  var quizzes = S.filter(function (s) { return s.quiz; }), main_ = quizzes.filter(function (s) { return s.last; })[0] || quizzes[quizzes.length - 1];

  function ask(q, all, n) {
    var box = document.createElement('div'), said = document.createElement('div'), tries = 0; box.className = 'ask'; box.innerHTML = q.ask; said.className = 'said'; said.setAttribute('aria-live', 'polite'); all.list.push(null);
    q.choices.forEach(function (c, i) { var l = document.createElement('label'); l.innerHTML = '<input type="radio" name="q' + n + '"><div>' + c.html + '</div>'; l.firstChild.value = i; box.append(l); });
    var b = document.createElement('button'); b.type = 'button'; b.className = 'btn'; b.textContent = 'Check';
    b.onclick = function () {
      var got = box.querySelector('input:checked'); if (!got) return;
      var c = q.choices[got.value]; tries++; said.innerHTML = '<p class="' + (c.ok ? 'good' : 'bad') + '">' + (c.ok ? 'Correct!' : 'Not quite. Try again.') + '</p>' + c.why;
      if (!c.ok) return;
      b.disabled = true; all.list[n] = tries === 1;
      if (all.list.indexOf(null) < 0) { var r = all.list.filter(Boolean).length, m = all.list.length; all.end.textContent = 'You got ' + r + ' of ' + m + ' right first time.'; if (all.counts) parent.postMessage({ type: 'vacademy:complete', score: r, maxScore: m, wrong: m - r }, '*'); }
    };
    box.append(b, said); return box;
  }
  /** A simulation made for a wide screen is shown whole, made smaller to fit. */
  function lay(f) { var w = stage.clientWidth, h = stage.clientHeight, need = Math.max(w, f.wide || 0), k = fit ? w / need : 1; f.style.width = need + 'px'; f.style.height = h / k + 'px'; f.style.transform = k < 1 ? 'scale(' + k + ')' : ''; stage.style.overflow = fit ? 'hidden' : 'auto'; $('fit').hidden = need <= w || !main.classList.contains('sim'); }
  window.addEventListener('message', function (e) {
    var d = e.data, f = Object.values(frames).find(function (x) { return x.contentWindow === e.source; }); if (!f || !d || d.type !== 'vacademy:vlab') return;
    if (d.wide > d.now + 12 && (f.grown = (f.grown || 0) + 1) < 4) { f.wide = Math.min(d.wide, 1700); lay(f); if (f.grown < 3) setTimeout(function () { f.contentWindow.postMessage('vacademy:vlab?', '*'); }, 300); }
  });
  window.addEventListener('resize', function () { if (frames[at]) lay(frames[at]); });

  function show() {
    var s = S[at], sim = s.kind === 'sim'; seen[at] = 1;
    main.classList.toggle('sim', sim); text.hidden = sim; stage.hidden = !sim; $('guide').hidden = !sim || !plan; $('fit').hidden = true; $('side').hidden = !(sim && guided && plan); main.classList.toggle('guided', !!(sim && guided && plan));
    $('go').hidden = sim; text.innerHTML = '';
    Object.keys(frames).forEach(function (k) { frames[k].style.display = +k === at ? 'block' : 'none'; });
    if (sim) {
      if (!frames[at]) { var f = frames[at] = document.createElement('iframe'); f.title = s.title; f.allow = 'fullscreen'; f.src = s.src; stage.append(f); }
      lay(frames[at]);
    } else {
      var h = document.createElement('h2'); h.textContent = s.title; text.append(h);
      if (s.html) { var d = document.createElement('div'); d.innerHTML = s.html; text.append(d); }
      if (s.quiz) { var all = { list: [], end: document.createElement('p'), counts: s === main_ }; all.end.className = 'good'; all.end.setAttribute('aria-live', 'polite'); s.quiz.forEach(function (q, i) { text.append(ask(q, all, i)); }); text.append(all.end); }
      text.scrollTop = 0;
    }
    var group; $('steps').replaceChildren(); $('step').replaceChildren();
    S.forEach(function (x, i) {
      if (x.group && x.group !== group) { var g = document.createElement('div'); g.className = 'group'; g.textContent = x.group; $('steps').append(g); } group = x.group;
      var b = document.createElement('button'); b.type = 'button'; b.textContent = x.title; b.dataset.n = i + 1; b.onclick = function () { go(i); };
      if (i === at) b.setAttribute('aria-current', 'step'); else if (seen[i]) b.className = 'seen';
      $('steps').append(b); $('step').add(new Option((i + 1) + '. ' + (x.group && x.title.indexOf(x.group) < 0 ? x.group + ': ' : '') + x.title, i, false, i === at));
    });
    $('at').textContent = (at + 1) + ' of ' + S.length; $('back').disabled = !at; $('next').disabled = at === S.length - 1;
  }
  function go(n) { at = Math.max(0, Math.min(n, S.length - 1)); show(); if (S[at].kind !== 'sim') text.focus({ preventScroll: true }); }
  $('back').onclick = function () { go(at - 1); }; $('next').onclick = function () { go(at + 1); }; $('step').onchange = function () { go(+this.value); }; $('go').onclick = function () { go(firstSim); };
  $('fit').onclick = function () { fit = !fit; this.setAttribute('aria-pressed', fit); lay(frames[at]); };
  if (plan) $('side').innerHTML = '<h2>Steps to follow</h2>' + plan.html;
  $('guide').onclick = function () { guided = !guided; this.setAttribute('aria-pressed', guided); this.textContent = guided ? 'Hide steps' : 'Show steps'; $('side').hidden = !guided; main.classList.toggle('guided', guided); lay(frames[at]); };
  if (document.fullscreenEnabled) $('full').onclick = function () { document.fullscreenElement ? document.exitFullscreen() : document.documentElement.requestFullscreen().catch(function () {}); }; else $('full').remove();
  var first = +new URLSearchParams(location.search).get('step'); go(first > 0 ? first - 1 : 0);
})();
