/**
 * Runs last in a robot page. Gears (github.com/QuirkyCort/gears) does the driving; this adds the task on top, one Run button,
 * the program and the robot side by side, the checks of our own tasks, and the message to the lesson when a task is done.
 */
(function () {
  var T = window.TASK, $id = function (i) { return document.getElementById(i); }, wide = function () { return innerWidth >= 820; };
  var used = false, done = false;

  // ---- top strip
  $id('title').textContent = T.title; $id('goal').textContent = T.goal; document.title = T.title; if (T.world === 'challenges_basic') document.body.classList.add('challenge');
  if (T.hint) { $id('tip').textContent = 'Hint: ' + T.hint; $id('help').onclick = function () { var on = $id('lesson').classList.toggle('open'); this.setAttribute('aria-expanded', on); setTimeout(fit, 0); }; } else $id('help').remove();
  function fit() { window.dispatchEvent(new Event('resize')); if (blockly.displayedWorkspace) Blockly.svgResize(blockly.displayedWorkspace); }

  // ---- the robot stays in view beside the program; on a phone it is a tab of its own
  simPanel.onInActive = function () { if (!wide() && !skulpt.running) babylon.engine.stopRenderLoop(); };
  addEventListener('resize', function () { if (wide() && babylon.engine && babylon.scene) { simPanel.onActive(); if ($('.panelTabs .active').attr('id') === 'navSim') main.tabClicked('navBlocks'); } });

  // ---- one button to run and stop; a new run always starts from the beginning
  var icon = simPanel.setRunIcon;
  simPanel.setRunIcon = function (type) { icon.call(simPanel, type); var on = type !== 'run'; $id('go').textContent = on ? '■ Stop' : '▶ Run'; $id('go').classList.toggle('on', on); };
  function settle() { return new Promise(function (ok) { (function wait() { skulpt.running ? setTimeout(wait, 50) : ok(); })(); }); }
  function back() { skulpt.hardInterrupt = true; used = false; return settle().then(function () { return simPanel.resetSim(); }).then(function () { if (babylon.cameraMode === 'follow') babylon.resetCamera(); view(); }); }
  var busy = false;
  $id('go').onclick = function () {
    if (busy) return;
    if (skulpt.running) { skulpt.hardInterrupt = true; simPanel.setRunIcon('run'); if (babylon.world.stopSim && T.open) babylon.world.stopSim(); robot.reset(); return; }
    if (!wide()) main.tabClicked('navSim');
    busy = true; (used ? back() : Promise.resolve()).then(function () { busy = false; used = true; simPanel.runSim(); }, function (e) { busy = false; console.error(e); });
  };
  $id('again').onclick = function () { if (busy) return; busy = true; back().then(function () { busy = false; }, function () { busy = false; }); };

  // ---- messages in plain words, and the result for the lesson
  var show = window.acknowledgeDialog;
  function win() {
    if (!done) { done = true; parent.postMessage({ type: 'vacademy:complete', score: 1, maxScore: 1, wrong: 0 }, '*'); }
  }
  window.acknowledgeDialog = function (o, cb) {
    if (o && /COMPLETED/.test(o.title)) { o.title = 'Well done!'; win(); }
    if (o && o.title === 'Try Again!') o.title = 'Not yet';
    var d = show(o, cb); return d;
  };

  // ---- our own tasks
  var W = challenges_basic, named = function (i) { var all = babylon.scene.meshes; for (var k = 0; k < all.length; k++) if (new RegExp('^worldBaseObject_[a-z]+' + i + '$').test(all[k].id)) return all[k]; return null; };
  W.drawMissionButton = W.displayMission = function () {};
  W.stopSim = function () { W.ended = true; };
  if (T.check || T.open) {
    var next = 0, still = 0, ran = false, K = T.check || {};
    var load = W.load; W.load = function (s) { next = still = 0; ran = false; return load.call(W, s); };
    var tell = function (ok, text) { W.ended = true; if (ok) W.playVictory(); window.acknowledgeDialog({ title: ok ? 'COMPLETED!' : 'Try Again!', message: $('<p></p>').text(text) }); };
    W.render = function (delta) {
      W.parent.render(delta);
      if (T.open || W.ended || !W.started || Date.now() - W.challengeStartTime < 500) return;
      var at = robot.body.absolutePosition, slow = Math.abs(robot.leftWheel.speed) < 1 && Math.abs(robot.rightWheel.speed) < 1, over = !skulpt.running, ok = false, why = '';
      still = slow ? still + delta : 0; if (!slow) ran = true;
      var rest = still > 700 && (ran || over);
      if (at.y < -20) return tell(false, 'The robot fell off the field.');
      if (K.one !== undefined) { ok = rest && named(K.one).intersectsPoint(at); why = 'The robot stopped outside the green box.'; }
      if (K.multi) {
        var b = named(K.multi[next]); if (b && b.intersectsPoint(at)) { babylon.setMaterial(b, babylon.getMaterial(babylon.scene, '00ff0070')); next++; }
        ok = next === K.multi.length; why = 'You passed ' + next + ' of ' + K.multi.length + ' boxes. They have to be passed in order.';
      }
      if (K.push) { var m = named(K.push[0]).absolutePosition, z = named(K.push[1]).getBoundingInfo().boundingBox; ok = rest && m.x > z.minimumWorld.x && m.x < z.maximumWorld.x && m.z > z.minimumWorld.z && m.z < z.maximumWorld.z; why = 'The box is not in the green area yet.'; }
      if (K.clear) { var left = K.clear.filter(function (i) { var q = named(i).absolutePosition; return Math.hypot(q.x, q.z) < K.radius; }).length; ok = left === 0; why = left + (left === 1 ? ' can is' : ' cans are') + ' still in the circle.'; }
      if (ok) tell(true, 'It took ' + Math.round((Date.now() - W.challengeStartTime) / 100) / 10 + ' seconds.');
      else if (over && rest) tell(false, why);
    };
  }

  // ---- start: the right blocks, then a good view of the field
  function view() {
    var o = babylon.world.processedOptions || {}, far = 210, at = o.startPosXYZ || [0, 0, 0];
    if (T.world === 'challenges_basic') (o.objects || []).forEach(function (b) { if (b.position && b.physicsOptions === 'false' && b.color !== '#00ff0000') far = Math.max(far, 1.9 * Math.hypot(b.position[0] - at[0], b.position[1] - at[1]) + 40); });
    babylon.cameraArc.radius = Math.min(far, 400);
  }
  var begun = Date.now();
  (function ready() {
    if (!(babylon.scene && babylon.scene.isReady() && robot.body && blockly.displayedWorkspace && Object.keys(skulpt.preloadedLibs).length >= Object.keys(skulpt.externalLibs).length)) {
      if (Date.now() - begun > 60000) { $id('starting').textContent = 'The robot could not start. Check the connection and reload. A very old phone or browser may not be able to show 3D.'; return; }
      return void setTimeout(ready, 100);
    }
    if (T.show) {
      var all = [].map.call(blockly.toolboxXml.querySelectorAll('category'), function (c) { return c.id; });
      blockly.loadToolboxFilter({ deny: { categories: all.filter(function (c) { return T.show.indexOf(c) < 0; }), blocks: T.show.indexOf('Sensors') < 0 ? [] : blocksBut(['tw_color']) }, show: { categories: T.show, blocks: T.show.indexOf('Sensors') < 0 ? [] : ['tw_color'] } });
    }
    if (wide()) simPanel.onActive();
    simPanel.setRunIcon('run'); fit(); view(); blockly.displayedWorkspace.scroll(20, 10); $id('starting').remove(); window.ROBOT_READY = true;
  })();
  function blocksBut(keep) { return [].map.call(blockly.toolboxXml.querySelectorAll('#Sensors > block'), function (b) { return b.getAttribute('type'); }).filter(function (t) { return keep.indexOf(t) < 0; }); }
})();
