/*
 * Vacademy Meet: puts a "Share your screen" button into BBB's own action bar, right after the
 * camera button, where the desktop client shows its screen-share button. BBB hides its own button
 * on phones and tablets because their browsers cannot share a screen; the app can, natively.
 *
 * The button is a clone of BBB's camera button, so it looks and sits like BBB's own controls. A tap
 * goes to the app (Android: window.VacademyMeetNative, iOS: webkit.messageHandlers.vacademyMeet),
 * which runs the actual share. The app calls window.__vacademyMeet.setShareState('idle' | 'starting'
 * | 'live') to keep the icon in step.
 *
 * The iOS app bundles this same file (Xcode references it from here), so both apps run one copy.
 */
(function () {
  if (window.__vacademyMeet) return;
  var WRAP_ID = 'vacademy-meet-share-screen';
  var NOTE_ID = 'vacademy-meet-sharing-note';
  var PIP_STYLE_ID = 'vacademy-meet-pip-style';
  var PIP_CLASS = 'vacademy-meet-pip';
  var STAGE_ATTR = 'data-vacademy-pip-stage';
  var pipTimer = null;
  var BADGE_ID = 'vacademy-meet-pip-badge';
  var IDLE_ID = 'vacademy-meet-pip-idle';
  // Set by the app while its native preview of our share fills the small window under this page.
  var PREVIEW_CLASS = 'vacademy-meet-preview';
  var BAR_ID = 'vacademy-meet-share-bar';
  var PILL_ID = 'vacademy-meet-share-pill';
  var audioState = 'none'; // none | on | muted (device sound in the share)
  var CHAT_POP_ID = 'vacademy-meet-pip-chat';
  var seenMessages = typeof WeakSet === 'function' ? new WeakSet() : null;
  // Chat cards for an app that draws its own PiP window (iOS): drained by pipSnapshot().
  var pipQueue = [];
  var barHidden = false;
  var lastControls = '';
  var state = 'idle';
  var scheduled = false;

  // akka-apps EJECTS a non-presenter who publishes a screen share, so the app needs to know.
  // These BBB menu items are rendered (and kept mounted) only for the presenter; "Take presenter"
  // only for a moderator who is not. The slide toolbar is presenter-only too.
  function isPresenter() {
    if (document.querySelector('[data-test="takePresenter"]')) return false;
    return !!(
      document.getElementById('presentationToolbarWrapper') ||
      document.querySelector(
        '[data-test="managePresentations"],[data-test="polling"],' +
          '[data-test="shareExternalVideo"],[data-test="shareCameraAsContent"]'
      )
    );
  }

  function callNative(presenter) {
    try {
      if (window.VacademyMeetNative && window.VacademyMeetNative.onShareTapped) {
        window.VacademyMeetNative.onShareTapped(presenter);
      } else if (window.webkit && window.webkit.messageHandlers && window.webkit.messageHandlers.vacademyMeet) {
        window.webkit.messageHandlers.vacademyMeet.postMessage({ action: 'share', presenter: presenter });
      }
    } catch (e) {
      /* the app decides; nothing to do here */
    }
  }

  function paint(button) {
    var live = state === 'live';
    var text = live ? 'Stop sharing your screen' : state === 'starting' ? 'Starting screen share' : 'Share your screen';
    if (button.getAttribute('aria-label') !== text) button.setAttribute('aria-label', text);
    var face = button.firstElementChild;
    var icon = button.querySelector('i');
    if (icon) {
      var wanted = live ? 'icon-bbb-desktop' : 'icon-bbb-desktop_off';
      var cls = (icon.className.replace(/icon-bbb-[A-Za-z0-9_-]+/g, '') + ' ' + wanted).replace(/\s+/g, ' ').trim();
      if (icon.className !== cls) icon.className = cls;
    }
    if (face) {
      face.style.backgroundColor = live ? '#0F70D7' : '';
      face.style.color = live ? '#FFFFFF' : '';
    }
    button.style.opacity = state === 'starting' ? '0.6' : '';
    var label = button.lastElementChild;
    if (label && label !== face && label.textContent !== text) label.textContent = text;
  }

  // BBB gives the presenter's own client a screen-share area that waits for a local browser stream.
  // The app's share is native, so that area would spin forever; say what is happening instead.
  function decorateShareArea() {
    var area = document.getElementById('screenshareContainer');
    var note = document.getElementById(NOTE_ID);
    var sharing = state !== 'idle';
    if (!area || !sharing) {
      if (note) note.remove();
      return;
    }
    var hidden = area.querySelectorAll('#screenshareVideo, [data-test="screenshareConnecting"]');
    for (var i = 0; i < hidden.length; i++) {
      if (hidden[i].style.visibility !== 'hidden') hidden[i].style.visibility = 'hidden';
    }
    if (note && note.parentElement === area) return;
    if (note) note.remove();
    note = document.createElement('div');
    note.id = NOTE_ID;
    note.setAttribute('role', 'status');
    note.style.cssText =
      'position:absolute;inset:0;display:flex;flex-direction:column;align-items:center;justify-content:center;' +
      'gap:8px;padding:16px;text-align:center;color:#FFFFFF;background:#06172A;z-index:5;font-family:inherit;';
    var title = document.createElement('div');
    title.style.cssText = 'font-size:16px;font-weight:600;';
    title.textContent = 'You are sharing your screen';
    var detail = document.createElement('div');
    detail.style.cssText = 'font-size:13px;opacity:0.8;max-width:320px;';
    detail.textContent = 'Students can see your screen. Switch to the app you want to show; this class stays open in a small window.';
    note.appendChild(title);
    note.appendChild(detail);
    if (getComputedStyle(area).position === 'static') area.style.position = 'relative';
    area.appendChild(note);
  }

  function callNativeAction(method) {
    try {
      if (window.VacademyMeetNative && window.VacademyMeetNative[method]) {
        window.VacademyMeetNative[method]();
      } else if (window.webkit && window.webkit.messageHandlers && window.webkit.messageHandlers.vacademyMeet) {
        window.webkit.messageHandlers.vacademyMeet.postMessage({ action: method });
      }
    } catch (e) {
      /* the app decides; nothing to do here */
    }
  }

  function barButton(text, role, primary, onClick) {
    var b = document.createElement('button');
    b.type = 'button';
    b.textContent = text;
    b.setAttribute('data-role', role);
    b.style.cssText =
      'border:0;cursor:pointer;font:600 13px/1 system-ui,sans-serif;padding:9px 12px;border-radius:6px;white-space:nowrap;' +
      (primary ? 'background:#8AB4F8;color:#202124;' : 'background:transparent;color:#8AB4F8;');
    b.addEventListener(
      'click',
      function (event) {
        event.preventDefault();
        event.stopPropagation();
        onClick();
      },
      true
    );
    return b;
  }

  // A BBB dialog (camera preview, settings, ...) or menu (+, reactions, ...) is open. The bar sits
  // above everything, right where their buttons are, so it steps aside meanwhile. BBB keeps its
  // closed menus mounted with aria-hidden="true".
  function overlayOpen() {
    return !!document.querySelector('.ReactModal__Overlay, .MuiModal-root:not([aria-hidden="true"])');
  }

  // Meet / Chrome style "You are sharing your screen" bar inside the class, with Mute audio,
  // Hide and Stop sharing. Hide collapses it to a small "Sharing" pill that brings it back. It sits
  // above BBB's action bar and above BBB's "unmute yourself" hint that appears just over it.
  function paintBar() {
    var inPip = document.documentElement.classList.contains(PIP_CLASS);
    var bar = document.getElementById(BAR_ID);
    var pill = document.getElementById(PILL_ID);
    if (state !== 'live' || inPip) {
      if (bar) bar.style.display = 'none';
      if (pill) pill.style.display = 'none';
      if (state !== 'live') barHidden = false;
      return;
    }
    if (!bar) {
      bar = document.createElement('div');
      bar.id = BAR_ID;
      bar.setAttribute('role', 'status');
      bar.style.cssText =
        'position:fixed;left:50%;bottom:calc(env(safe-area-inset-bottom, 0px) + 150px);transform:translateX(-50%);' +
        'z-index:2147482000;display:flex;align-items:center;flex-wrap:wrap;justify-content:center;gap:6px;' +
        'width:max-content;max-width:calc(100vw - 24px);box-sizing:border-box;padding:6px 8px 6px 14px;border-radius:10px;' +
        'background:#202124;color:#E8EAED;font:500 14px/1.2 system-ui,sans-serif;box-shadow:0 4px 16px rgba(0,0,0,.45);';
      var label = document.createElement('span');
      label.style.cssText = 'display:flex;align-items:center;gap:8px;padding-right:6px;';
      label.innerHTML = '<span style="width:8px;height:8px;border-radius:50%;background:#F28B82;display:inline-block"></span>';
      label.appendChild(document.createTextNode('You are sharing your screen'));
      bar.appendChild(label);
      bar.appendChild(barButton('Mute audio', 'audio', false, function () { callNativeAction('onToggleShareAudio'); }));
      bar.appendChild(barButton('Hide', 'hide', false, function () { barHidden = true; paintBar(); }));
      bar.appendChild(barButton('Stop sharing', 'stop', true, function () { callNativeAction('onStopShare'); }));
      document.body.appendChild(bar);
    }
    if (!pill) {
      pill = document.createElement('button');
      pill.id = PILL_ID;
      pill.type = 'button';
      pill.textContent = '\u25CF Sharing';
      pill.style.cssText =
        'position:fixed;right:12px;bottom:calc(env(safe-area-inset-bottom, 0px) + 150px);z-index:2147482000;border:0;' +
        'cursor:pointer;background:#202124;color:#F28B82;font:600 12px/1 system-ui,sans-serif;padding:8px 12px;' +
        'border-radius:999px;box-shadow:0 2px 10px rgba(0,0,0,.45);';
      pill.addEventListener('click', function (event) {
        event.preventDefault();
        barHidden = false;
        paintBar();
      });
      document.body.appendChild(pill);
    }
    // Centre over BBB's own action bar (the main area), so side panels are never covered.
    var actions = document.getElementById('ActionsBar');
    var rect = actions ? actions.getBoundingClientRect() : null;
    if (rect && rect.width > 0) {
      bar.style.left = Math.round(rect.left + rect.width / 2) + 'px';
      bar.style.maxWidth = Math.max(240, Math.round(rect.width - 16)) + 'px';
      pill.style.right = Math.max(12, Math.round(window.innerWidth - rect.right + 12)) + 'px';
    }
    var covered = overlayOpen();
    bar.style.display = barHidden || covered ? 'none' : 'flex';
    pill.style.display = barHidden && !covered ? 'block' : 'none';
    var audioButton = bar.querySelector('[data-role="audio"]');
    if (audioButton) {
      audioButton.style.display = audioState === 'none' ? 'none' : '';
      var text = audioState === 'muted' ? 'Unmute audio' : 'Mute audio';
      if (audioButton.textContent !== text) audioButton.textContent = text;
    }
  }

  function ensure() {
    scheduled = false;
    if (document.documentElement.classList.contains(PIP_CLASS)) scanToasts();
    // BBB re-lays out a moment after a resize / PiP exit / side panel change: follow its action bar,
    // and step aside for its dialogs and menus.
    if (state === 'live') paintBar();
    decorateShareArea();
    var camera = document.querySelector('[data-test="joinVideo"]');
    var slot = camera && camera.parentElement;
    if (!slot || !slot.parentElement) return;
    var mine = document.getElementById(WRAP_ID);
    if (mine && mine.parentElement === slot.parentElement && mine.previousElementSibling === slot) return;
    if (mine) mine.remove();
    mine = slot.cloneNode(true);
    mine.id = WRAP_ID;
    var button = mine.querySelector('button');
    if (!button) return;
    button.removeAttribute('id');
    button.setAttribute('data-test', 'vacademyShareScreen');
    button.setAttribute('aria-disabled', 'false');
    button.addEventListener(
      'click',
      function (event) {
        event.preventDefault();
        event.stopPropagation();
        callNative(isPresenter());
      },
      true
    );
    slot.parentElement.insertBefore(mine, slot.nextSibling);
    paint(button);
  }

  function schedule() {
    if (scheduled) return;
    scheduled = true;
    (window.requestAnimationFrame || window.setTimeout)(ensure);
  }

  // Picture-in-picture, Google Meet style: the small window shows ONE live area of the class at
  // full size (someone else's screen share, else the cameras, else the whiteboard) and hides BBB's
  // bars and side panels. Pure CSS on top of BBB's own layout; leaving PiP restores everything.
  function ensurePipStyle() {
    if (document.getElementById(PIP_STYLE_ID)) return;
    var style = document.createElement('style');
    style.id = PIP_STYLE_ID;
    style.textContent =
      'html.' + PIP_CLASS + ',html.' + PIP_CLASS + ' body{background:#06172A !important;overflow:hidden !important;}' +
      'html.' + PIP_CLASS + ' body *{visibility:hidden !important;}' +
      // The app's preview of our share shows through: only the chat cards and the badge stay.
      'html.' + PIP_CLASS + '.' + PREVIEW_CLASS + ',html.' + PIP_CLASS + '.' + PREVIEW_CLASS +
      ' body{background:transparent !important;}' +
      'html.' + PIP_CLASS + ' [' + STAGE_ATTR + '],html.' + PIP_CLASS + ' [' + STAGE_ATTR + '] *{visibility:visible !important;}' +
      'html.' + PIP_CLASS + ' [' + STAGE_ATTR + ']{position:fixed !important;left:0 !important;top:0 !important;right:0 !important;' +
      'bottom:0 !important;width:100vw !important;height:100vh !important;max-width:none !important;max-height:none !important;' +
      'margin:0 !important;z-index:2147483000 !important;background:#06172A !important;}' +
      // Ancestors with transform / contain / filter turn position:fixed into "relative to me";
      // neutralise them so the stage covers exactly the PiP window.
      'html.' + PIP_CLASS + ' *:has([' + STAGE_ATTR + ']){transform:none !important;filter:none !important;' +
      'contain:none !important;will-change:auto !important;perspective:none !important;}' +
      // BBB sizes the camera grid for its own layout (inline px); let it fill the window instead.
      'html.' + PIP_CLASS + ' [' + STAGE_ATTR + '] > div{height:100% !important;min-height:100% !important;}' +
      'html.' + PIP_CLASS + ' [' + STAGE_ATTR + '] [data-test="webcamVideoList"]{width:100% !important;height:100% !important;' +
      'max-width:none !important;max-height:none !important;gap:4px !important;padding:4px !important;box-sizing:border-box !important;}' +
      'html.' + PIP_CLASS + ' [' + STAGE_ATTR + '] [data-test="webcamVideoItem"],' +
      'html.' + PIP_CLASS + ' [' + STAGE_ATTR + '] [data-test="webcamItem"]{width:100% !important;height:100% !important;' +
      'max-width:none !important;max-height:none !important;}' +
      'html.' + PIP_CLASS + ' #' + NOTE_ID + '{display:none !important;}' +
      // BBB's own toasts are sized for the full screen and stay hidden here; chat ones are re-shown
      // as compact cards (see scanToasts / popChat).
      // Reactions (BBB's floating emojis) over the small window too.
      'html.' + PIP_CLASS + ' [data-test="emojiRain"],html.' + PIP_CLASS + ' [data-test="emojiRain"] *{visibility:visible !important;}' +
      'html.' + PIP_CLASS + ' [data-test="emojiRain"]{position:fixed !important;left:0 !important;top:0 !important;' +
      'width:100vw !important;height:100vh !important;z-index:2147483001 !important;pointer-events:none !important;}' +
      '#' + CHAT_POP_ID + '{display:none;}' +
      'html.' + PIP_CLASS + ' #' + CHAT_POP_ID + ',html.' + PIP_CLASS + ' #' + CHAT_POP_ID + ' *{visibility:visible !important;}' +
      // Meet-style chat cards: bottom-left, name + up to two lines, newest at the bottom.
      'html.' + PIP_CLASS + ' #' + CHAT_POP_ID + '{display:flex;flex-direction:column;align-items:flex-start;gap:4px;' +
      'position:fixed;left:6px;right:6px;bottom:6px;z-index:2147483003;pointer-events:none;}' +
      '#' + CHAT_POP_ID + ' .vm-card{display:flex;align-items:flex-start;gap:7px;max-width:100%;box-sizing:border-box;' +
      'padding:6px 10px 6px 6px;border-radius:10px;background:#202124;color:#E8EAED;' +
      'box-shadow:0 2px 10px rgba(0,0,0,.45);font:400 12px/1.3 system-ui,-apple-system,Roboto,sans-serif;' +
      'animation:vm-card-in .18s ease-out;}' +
      '#' + CHAT_POP_ID + ' .vm-avatar{flex:none;width:22px;height:22px;border-radius:50%;background:#1A73E8;color:#FFFFFF;' +
      'font:600 11px/22px system-ui,-apple-system,Roboto,sans-serif;text-align:center;text-transform:uppercase;}' +
      '#' + CHAT_POP_ID + ' .vm-body{min-width:0;}' +
      '#' + CHAT_POP_ID + ' .vm-name{font-weight:600;color:#8AB4F8;font-size:11px;white-space:nowrap;overflow:hidden;' +
      'text-overflow:ellipsis;}' +
      '#' + CHAT_POP_ID + ' .vm-tag{font-weight:400;color:#9AA0A6;}' +
      '#' + CHAT_POP_ID + ' .vm-text{display:-webkit-box;-webkit-line-clamp:2;-webkit-box-orient:vertical;overflow:hidden;' +
      'overflow-wrap:anywhere;}' +
      '@keyframes vm-card-in{from{opacity:0;transform:translateY(6px);}to{opacity:1;transform:none;}}' +
      // The smallest window: one card, one line, no avatar.
      '@media (max-height:170px){#' + CHAT_POP_ID + ' .vm-card:not(:last-child){display:none;}' +
      '#' + CHAT_POP_ID + ' .vm-avatar{display:none;}#' + CHAT_POP_ID + ' .vm-card{padding:4px 8px;}' +
      '#' + CHAT_POP_ID + ' .vm-text{-webkit-line-clamp:1;}}' +
      // Nothing live to show (no share from others, no cameras, no slide): a Meet-style card.
      '#' + IDLE_ID + '{display:none;}' +
      'html.' + PIP_CLASS + ' #' + IDLE_ID + '[' + STAGE_ATTR + ']{display:block;}' +
      '#' + IDLE_ID + ' .vm-idle{display:flex;flex-direction:column;align-items:center;justify-content:center;gap:6px;' +
      'height:100%;padding:12px;box-sizing:border-box;text-align:center;color:#E8EAED;' +
      'font:400 12px/1.3 system-ui,-apple-system,Roboto,sans-serif;}' +
      '#' + IDLE_ID + ' .vm-idle-icon{display:flex;align-items:center;justify-content:center;width:44px;height:44px;' +
      'border-radius:50%;background:#1A73E8;}' +
      '#' + IDLE_ID + ' .vm-idle-title{display:block;font-weight:600;font-size:15px;}' +
      '#' + IDLE_ID + ' .vm-idle-sub{display:block;color:#9AA0A6;}' +
      // The others in the class, Meet style: their BBB avatar colour and initials.
      '#' + IDLE_ID + ' .vm-idle-people{display:flex;gap:6px;margin-top:4px;}' +
      '#' + IDLE_ID + ' .vm-person{display:flex;align-items:center;justify-content:center;width:28px;height:28px;' +
      'border-radius:50%;background:#5F6368;color:#FFFFFF;font:600 11px/1 system-ui,-apple-system,Roboto,sans-serif;' +
      'text-transform:capitalize;}' +
      '#' + IDLE_ID + ' .vm-more{background:#3C4043;color:#E8EAED;}' +
      '@media (max-height:170px){#' + IDLE_ID + ' .vm-idle-icon,#' + IDLE_ID + ' .vm-idle-sub{display:none;}' +
      '#' + IDLE_ID + ' .vm-person{width:22px;height:22px;font-size:10px;}}' +
      // The card already says "You are presenting".
      'html.' + PIP_CLASS + ':has(#' + IDLE_ID + '[' + STAGE_ATTR + ']) #' + BADGE_ID + '{display:none;}' +
      '#' + BADGE_ID + '{display:none;}' +
      'html.' + PIP_CLASS + ' #' + BADGE_ID + '{display:block;visibility:visible !important;position:fixed;top:6px;left:6px;' +
      'z-index:2147483001;background:#DC2626;color:#FFFFFF;font:600 11px/1 system-ui,sans-serif;padding:5px 9px;' +
      'border-radius:999px;pointer-events:none;}';
    document.head.appendChild(style);
  }

  function visible(el) {
    if (!el) return false;
    var r = el.getBoundingClientRect();
    return r.width > 0 && r.height > 0 && getComputedStyle(el).display !== 'none';
  }

  // The slide / whiteboard area. BBB's top bar (#Navbar) holds a small whiteboard ICON with the
  // same data-test; it must never become the stage (the PiP would show the top bar).
  function whiteboardArea() {
    var boards = document.querySelectorAll('[data-test="mainWhiteboard"]');
    for (var i = 0; i < boards.length; i++) {
      var board = boards[i];
      if (board.closest('#Navbar') || !visible(board)) continue;
      var r = board.getBoundingClientRect();
      if (r.width < 80 || r.height < 48) continue;
      var host = board.closest('[id]');
      return host && host.id !== 'Navbar' && !host.querySelector('#Navbar') ? host : board;
    }
    return null;
  }

  var SCREEN_ICON =
    '<svg viewBox="0 0 24 24" width="22" height="22" fill="#FFFFFF" aria-hidden="true"><path d="M20 3H4c-1.1 0-2 .9-2 ' +
    '2v11c0 1.1.9 2 2 2h6v2H8v2h8v-2h-2v-2h6c1.1 0 2-.9 2-2V5c0-1.1-.9-2-2-2zm0 13H4V5h16v11z"/></svg>';
  var PEOPLE_ICON =
    '<svg viewBox="0 0 24 24" width="22" height="22" fill="#FFFFFF" aria-hidden="true"><path d="M16 11c1.66 0 2.99-1.34 ' +
    '2.99-3S17.66 5 16 5s-3 1.34-3 3 1.34 3 3 3zm-8 0c1.66 0 2.99-1.34 2.99-3S9.66 5 8 5 5 6.34 5 8s1.34 3 3 3zm0 2c-2.33 ' +
    '0-7 1.17-7 3.5V19h14v-2.5c0-2.33-4.67-3.5-7-3.5zm8 0c-.29 0-.62.02-.97.05 1.16.84 1.97 1.97 1.97 3.45V19h6v-2.5c0-2.33-4.67-3.5-7-3.5z"/></svg>';

  function idleStage() {
    var card = document.getElementById(IDLE_ID);
    if (!card) {
      card = document.createElement('div');
      card.id = IDLE_ID;
      card.innerHTML =
        '<div class="vm-idle"><span class="vm-idle-icon"></span><span class="vm-idle-title"></span>' +
        '<span class="vm-idle-sub"></span><span class="vm-idle-people"></span></div>';
      document.body.appendChild(card);
    }
    var mode = state === 'idle' ? 'idle' : 'presenting';
    if (card.getAttribute('data-mode') !== mode) {
      card.setAttribute('data-mode', mode);
      var presenting = mode === 'presenting';
      card.querySelector('.vm-idle-icon').innerHTML = presenting ? SCREEN_ICON : PEOPLE_ICON;
      card.querySelector('.vm-idle-title').textContent = presenting ? 'You are presenting' : 'Cameras are off';
      card.querySelector('.vm-idle-sub').textContent = presenting
        ? 'Everyone in the class can see your screen'
        : 'The class is live';
    }
    paintPeople(card.querySelector('.vm-idle-people'));
    return card;
  }

  // Everyone else in the class, from BBB's user list (which stays mounted in the small window).
  // A big class's list renders only the rows on screen, so the total comes from its "Users (N)".
  function classPeople() {
    var items = document.querySelectorAll('[data-test="userListItem"]');
    var list = [];
    for (var i = 0; i < items.length; i++) {
      var name = items[i].getAttribute('aria-label') || '';
      var avatar = items[i].querySelector('[data-test-avatar="userAvatar"]');
      var color = (avatar && avatar.getAttribute('color')) || '';
      list.push({
        name: name,
        initials: ((avatar && avatar.textContent) || name || '?').trim().slice(0, 2),
        color: /^#[0-9a-f]{3,8}$/i.test(color) ? color : '',
      });
    }
    var total = list.length;
    var labels = document.querySelectorAll('[data-test="userListContent"] span');
    for (var j = 0; j < labels.length; j++) {
      if (labels[j].children.length) continue;
      var count = /^[^()]*\((\d+)\)\s*$/.exec(labels[j].textContent || '');
      if (count) {
        total = Math.max(list.length, parseInt(count[1], 10) - 1); // the count includes you
        break;
      }
    }
    return { list: list, total: total };
  }

  var MAX_AVATARS = 5;
  function paintPeople(row) {
    if (!row) return;
    var people = classPeople();
    var shown = Math.min(people.list.length, MAX_AVATARS);
    var key = people.total + ':';
    for (var i = 0; i < shown; i++) key += people.list[i].name + people.list[i].color + ',';
    if (row.getAttribute('data-key') === key) return; // the card is re-checked every second
    row.setAttribute('data-key', key);
    row.textContent = '';
    for (var k = 0; k < shown; k++) {
      var person = document.createElement('span');
      person.className = 'vm-person';
      person.textContent = people.list[k].initials;
      person.title = people.list[k].name;
      if (people.list[k].color) person.style.background = people.list[k].color;
      row.appendChild(person);
    }
    if (people.total > shown) {
      var more = document.createElement('span');
      more.className = 'vm-person vm-more';
      more.textContent = '+' + (people.total - shown);
      row.appendChild(more);
    }
    row.style.display = row.children.length ? '' : 'none';
  }

  function pickStage() {
    if (document.documentElement.classList.contains(PREVIEW_CLASS)) return null;
    var share = document.getElementById('screenshareContainer');
    var shareVideo = document.getElementById('screenshareVideo');
    // Someone else's share (ours has no video in this page: the app sends it natively).
    if (state === 'idle' && visible(share) && shareVideo && shareVideo.srcObject) return share;
    var cameras = document.getElementById('cameraDock');
    if (visible(cameras) && cameras.querySelector('[data-test="webcamItem"], video')) return cameras;
    // While we present, the slide is hidden behind our share; show the presenting card instead.
    var board = state === 'idle' ? whiteboardArea() : null;
    if (board) return board;
    if (visible(cameras)) return cameras;
    return idleStage();
  }

  // Mic / camera state for the PiP window's own buttons (BBB's action-bar markup).
  function micState() {
    if (document.querySelector('[data-test="muteMicButton"]')) return 'on';
    if (document.querySelector('[data-test="unmuteMicButton"]')) return 'off';
    return 'none'; // listen-only or no audio yet
  }

  function cameraState() {
    if (document.querySelector('[data-test="leaveVideo"]')) return 'on';
    var join = document.querySelector('[data-test="joinVideo"]');
    if (!join) return 'none';
    return /stop/i.test(join.getAttribute('aria-label') || '') ? 'on' : 'off';
  }

  function reportControls(force) {
    var mic = micState();
    var cam = cameraState();
    var key = mic + ',' + cam;
    if (!force && key === lastControls) return;
    lastControls = key;
    try {
      if (window.VacademyMeetNative && window.VacademyMeetNative.onControls) {
        window.VacademyMeetNative.onControls(mic, cam);
      } else if (window.webkit && window.webkit.messageHandlers && window.webkit.messageHandlers.vacademyMeet) {
        window.webkit.messageHandlers.vacademyMeet.postMessage({ action: 'controls', mic: mic, camera: cam });
      }
    } catch (e) {
      /* nothing to do */
    }
  }

  function clickFirst(selectors) {
    for (var i = 0; i < selectors.length; i++) {
      var el = document.querySelector(selectors[i]);
      if (el) {
        el.click();
        return true;
      }
    }
    return false;
  }

  function paintBadge(inPip) {
    var badge = document.getElementById(BADGE_ID);
    if (!badge) {
      badge = document.createElement('div');
      badge.id = BADGE_ID;
      badge.textContent = '\u25CF Presenting';
      document.body.appendChild(badge);
    }
    badge.style.opacity = inPip && state !== 'idle' ? '1' : '0';
  }

  // Chat in the small window, as Meet-style cards (popChat). Two sources:
  //  - BBB's own chat alerts (public and private), which BBB raises only for a chat whose panel is
  //    closed. setPip closes the open chat panel for the small window (and reopens it after), and
  //    scanToasts re-shows each alert as a card.
  //  - Fallback, if the panel stays open: new messages read from the (hidden) panel. Own messages
  //    are skipped.
  function messageSender(item) {
    var time = item.querySelector('time');
    var header = time && time.parentElement;
    var name = header && header.firstElementChild;
    return name && name !== time ? (name.textContent || '').trim() : '';
  }

  var lastSender = '';
  function markChatSeen() {
    if (!seenMessages) return;
    var items = document.querySelectorAll('[data-test="chatMessageItem"]');
    for (var i = 0; i < items.length; i++) seenMessages.add(items[i]);
  }

  function scanChat() {
    if (!seenMessages) return;
    var me = '';
    try {
      me = sessionStorage.getItem('BBB_fullname') || '';
      me = JSON.parse(me) || me;
    } catch (e) {
      /* raw string */
    }
    var items = document.querySelectorAll('[data-test="chatMessageItem"]');
    for (var i = 0; i < items.length; i++) {
      var item = items[i];
      if (seenMessages.has(item)) continue;
      seenMessages.add(item);
      var content = item.querySelector('[data-test="messageContent"]');
      if (!content) continue; // system lines ("X is now the presenter")
      // BBB prints the name only on the first of consecutive messages from one person.
      var sender = '';
      for (var j = i; j >= 0 && !sender; j--) sender = messageSender(items[j]);
      sender = sender || lastSender;
      if (sender) lastSender = sender;
      if (sender && me && sender === me) continue;
      popChat(sender, (content.textContent || '').replace(/\s+/g, ' ').trim());
    }
  }

  // BBB's chat alert: a toast whose content is the sender's name (h3) followed by the message.
  // Other toasts (presenter changes, recording, ...) have no h3 and are not re-shown.
  function scanToasts() {
    if (!seenMessages) return;
    var toasts = document.querySelectorAll('.Toastify__toast');
    for (var i = 0; i < toasts.length; i++) {
      var toast = toasts[i];
      if (seenMessages.has(toast)) continue;
      seenMessages.add(toast);
      var name = toast.querySelector('h3');
      if (!name) continue;
      var text = '';
      for (var n = name.nextElementSibling; n; n = n.nextElementSibling) text += ' ' + (n.textContent || '');
      text = text.replace(/\s+/g, ' ').trim();
      var title = toast.querySelector('[data-test="toastSmallMsg"]');
      var isPrivate = /private/i.test((title && title.textContent) || '');
      popChat((name.textContent || '').trim(), text, isPrivate);
    }
  }

  function popChat(sender, text, isPrivate) {
    if (!text) return;
    pipQueue.push({ sender: sender || '', text: text.length > 200 ? text.slice(0, 197) + '...' : text, private: !!isPrivate });
    while (pipQueue.length > 6) pipQueue.shift();
    var box = document.getElementById(CHAT_POP_ID);
    if (!box) {
      box = document.createElement('div');
      box.id = CHAT_POP_ID;
      document.body.appendChild(box);
    }
    var card = document.createElement('div');
    card.className = 'vm-card';
    var avatar = document.createElement('div');
    avatar.className = 'vm-avatar';
    avatar.textContent = (sender || '?').charAt(0);
    var body = document.createElement('div');
    body.className = 'vm-body';
    var who = document.createElement('div');
    who.className = 'vm-name';
    who.textContent = sender || 'New message';
    if (isPrivate) {
      var tag = document.createElement('span');
      tag.className = 'vm-tag';
      tag.textContent = ' \u00B7 private';
      who.appendChild(tag);
    }
    var line = document.createElement('div');
    line.className = 'vm-text';
    line.textContent = text.length > 200 ? text.slice(0, 197) + '...' : text;
    body.appendChild(who);
    body.appendChild(line);
    card.appendChild(avatar);
    card.appendChild(body);
    box.appendChild(card);
    while (box.children.length > 2) box.removeChild(box.firstChild);
    setTimeout(function () {
      if (card.parentNode) card.parentNode.removeChild(card);
    }, 7000);
  }

  // The open chat panel (public or private), by its entry in BBB's chat list.
  var reopenChat = null;
  function closeChatPanel() {
    var open = document.querySelector('[data-test="chatButton"][aria-expanded="true"]');
    var closer = document.querySelector('[data-test="hidePublicChat"],[data-test="closePrivateChat"]');
    if (!open && !closer) return;
    var first = document.querySelector('[data-test="chatButton"]'); // the public chat comes first
    reopenChat = open
      ? open.getAttribute('aria-label')
      : closer.getAttribute('data-test') === 'hidePublicChat' && first
        ? first.getAttribute('aria-label')
        : null;
    // NOT [data-test=togglePublicChat]: that is "Lock public chat".
    if (closer) closer.click();
    else open.click();
  }

  function reopenChatPanel() {
    var label = reopenChat;
    reopenChat = null;
    if (!label) return;
    // After BBB has re-laid out for the full window.
    setTimeout(function () {
      if (document.documentElement.classList.contains(PIP_CLASS)) return;
      var items = document.querySelectorAll('[data-test="chatButton"]');
      for (var i = 0; i < items.length; i++) {
        if (items[i].getAttribute('aria-label') !== label) continue;
        if (items[i].getAttribute('aria-expanded') !== 'true') items[i].click();
        return;
      }
    }, 400);
  }

  function markStage() {
    scanChat();
    paintBadge(document.documentElement.classList.contains(PIP_CLASS));
    reportControls(false);
    var stage = pickStage();
    var old = document.querySelectorAll('[' + STAGE_ATTR + ']');
    for (var i = 0; i < old.length; i++) if (old[i] !== stage) old[i].removeAttribute(STAGE_ATTR);
    if (stage && !stage.hasAttribute(STAGE_ATTR)) stage.setAttribute(STAGE_ATTR, '');
  }

  function setPip(on) {
    ensurePipStyle();
    document.documentElement.classList.toggle(PIP_CLASS, !!on);
    if (pipTimer) {
      clearInterval(pipTimer);
      pipTimer = null;
    }
    paintBar();
    if (on) {
      closeChatPanel(); // so BBB raises its chat alerts, shown as cards here
      markChatSeen(); // only messages that arrive while the window is small pop up
      reportControls(true);
      markStage();
      // Cameras come and go; keep the best area on stage while the window is small.
      pipTimer = setInterval(markStage, 1000);
    } else {
      var marked = document.querySelectorAll('[' + STAGE_ATTR + ']');
      for (var i = 0; i < marked.length; i++) marked[i].removeAttribute(STAGE_ATTR);
      var box = document.getElementById(CHAT_POP_ID);
      if (box) box.textContent = '';
      reopenChatPanel();
    }
    // BBB re-lays out on resize; nudge it so the stage fills the new window size.
    window.dispatchEvent(new Event('resize'));
  }

  window.__vacademyMeet = {
    setPip: setPip,
    // For an app whose PiP window is native (iOS cannot show the page there): who is in the class,
    // whether we present, and the chat messages that arrived since the last call.
    pipSnapshot: function () {
      if (document.documentElement.classList.contains(PIP_CLASS)) {
        scanToasts();
        scanChat();
      }
      var people = classPeople();
      var chats = pipQueue;
      pipQueue = [];
      return JSON.stringify({
        sharing: state,
        people: people.list.slice(0, MAX_AVATARS),
        total: people.total,
        chats: chats,
      });
    },
    setPreview: function (on) {
      ensurePipStyle();
      document.documentElement.classList.toggle(PREVIEW_CLASS, !!on);
      if (document.documentElement.classList.contains(PIP_CLASS)) markStage();
    },
    controls: function () {
      reportControls(true);
    },
    toggleMic: function () {
      clickFirst(['[data-test="muteMicButton"]', '[data-test="unmuteMicButton"]']);
      setTimeout(function () { reportControls(true); }, 400);
    },
    toggleCamera: function () {
      clickFirst(['[data-test="leaveVideo"]', '[data-test="joinVideo"]']);
      setTimeout(function () { reportControls(true); }, 600);
    },
    isPresenter: isPresenter,
    setShareState: function (next, audio) {
      state = next;
      audioState = audio || 'none';
      paintBar();
      var button = document.querySelector('#' + WRAP_ID + ' button');
      if (button) paint(button);
      decorateShareArea();
    },
  };
  new MutationObserver(function () {
    // Chat alerts are caught as they appear: a background page gets no animation frames.
    if (document.documentElement.classList.contains(PIP_CLASS)) scanToasts();
    schedule();
  }).observe(document.documentElement, { childList: true, subtree: true });
  window.addEventListener('resize', function () { paintBar(); });
  schedule();
})();
