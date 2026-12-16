/** Shows one coding project step by step: tasks to tick, hints, Scratch blocks, a short quiz. Runs without storage. */
(function () {
  var P = window.PROJECT, $ = function (id) { return document.getElementById(id); }, text = $('text');
  var names = { en: 'English', hi: 'हिन्दी', mr: 'मराठी', te: 'తెలుగు', kn: 'ಕನ್ನಡ' }, langs = Object.keys(P.talks), at = 0, seen = {}, ticks = {}, sent = false;
  var lang = new URLSearchParams(location.search).get('lang'); if (!P.talks[lang]) lang = 'en';
  langs.forEach(function (l) { $('lang').add(new Option(names[l], l, false, l === lang)); });
  $('lang').hidden = langs.length < 2;
  if (P.tool) $('tool').href = P.tool[1]; else $('tool').hidden = true;
  function words() { return P.words[lang]; }

  function ask(q, all) {
    var box = document.createElement('div'), said = document.createElement('div'), tries = 0, id = 'q' + all.list.length;
    box.className = 'ask'; box.innerHTML = q.ask; said.className = 'said'; said.setAttribute('aria-live', 'polite'); all.list.push(null);
    var me = all.list.length - 1;
    q.choices.forEach(function (c, i) {
      var l = document.createElement('label'); l.innerHTML = '<input type="radio" name="' + id + '"><div>' + c.html + '</div>'; l.firstChild.value = i; box.append(l);
    });
    var b = document.createElement('button'); b.type = 'button'; b.className = 'btn'; b.textContent = words().check;
    b.onclick = function () {
      var got = box.querySelector('input:checked'); if (!got) return;
      var c = q.choices[got.value]; tries++;
      said.innerHTML = '<p class="' + (c.ok ? 'good' : 'bad') + '">' + (c.ok ? words().right : words().wrong) + '</p>' + c.why;
      if (!c.ok) return;
      b.disabled = true; all.list[me] = tries === 1;
      if (all.list.indexOf(null) < 0) {
        var n = all.list.filter(Boolean).length, m = all.list.length;
        all.end.textContent = words().quiz.replace('{n}', n).replace('{m}', m);
        if (!sent) { sent = true; parent.postMessage({ type: 'vacademy:complete', score: n, maxScore: m, wrong: m - n }, '*'); }
      }
    };
    box.append(b, said); return box;
  }

  function show() {
    var t = P.talks[lang], s = t.steps[at]; seen[at] = 1;
    document.documentElement.lang = lang; text.innerHTML = s.html;
    if (!/<h[12]/.test(s.html)) text.insertAdjacentHTML('afterbegin', '<h2></h2>'), text.firstChild.textContent = s.title;
    if (s.quiz) {
      var all = { list: [], end: document.createElement('p') }; all.end.className = 'good'; all.end.setAttribute('aria-live', 'polite');
      s.quiz.forEach(function (q) { text.append(ask(q, all)); }); text.append(all.end);
    }
    text.querySelectorAll('.tick').forEach(function (b, i) {
      var k = at + '-' + i; b.setAttribute('aria-pressed', !!ticks[k]);
      b.onclick = function () { ticks[k] = !ticks[k]; b.setAttribute('aria-pressed', ticks[k]); };
    });
    text.querySelectorAll('pre.blocks').forEach(function (pre, i) { pre.id = 'blocks' + i; try { scratchblocks.renderMatching('#' + pre.id, { style: 'scratch3', languages: ['en', 'hi'], scale: 0.75 }); } catch (e) { console.error(e); } });
    text.scrollTop = 0;
    $('steps').replaceChildren(); $('step').replaceChildren();
    t.steps.forEach(function (x, i) {
      var b = document.createElement('button'); b.type = 'button'; b.textContent = x.title; b.dataset.n = i + 1; b.onclick = function () { go(i); };
      if (i === at) b.setAttribute('aria-current', 'step'); else if (seen[i]) b.className = 'seen';
      $('steps').append(b); $('step').add(new Option((i + 1) + '. ' + x.title, i, false, i === at));
    });
    $('at').textContent = (at + 1) + ' ' + words().of + ' ' + t.steps.length;
    $('back').textContent = words().back; $('next').textContent = words().next; $('back').disabled = !at; $('next').disabled = at === t.steps.length - 1;
    if (P.tool) $('tool').textContent = (lang === 'en' ? words().open + ' ' + P.tool[0] : P.tool[0]) + ' ↗';
  }
  function go(n) { at = Math.max(0, Math.min(n, P.talks[lang].steps.length - 1)); show(); text.focus({ preventScroll: true }); }
  $('back').onclick = function () { go(at - 1); }; $('next').onclick = function () { go(at + 1); };
  $('step').onchange = function () { go(+this.value); }; $('lang').onchange = function () { lang = this.value; sent = false; go(at); };
  show();
})();
