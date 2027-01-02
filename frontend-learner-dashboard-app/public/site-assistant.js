/*! Vacademy Site Assistant loader. data-key, data-site, [data-position, data-api-base, data-launcher="none"].
 * Session made here on first open; its token goes to the iframe only by postMessage to its origin.
 * The page's own buttons can open the chat: window.VacademyAssistant.open({ prompt }) (prompt optional, sent). */
(function () {
"use strict";
var NS = "vacademy-site-assistant", w = window, d = document, L = location, ls = "localStorage", ss = "sessionStorage";
if (w.__vacademySiteAssistant) return;
var sc = d.currentScript || [].slice.call(d.querySelectorAll('script[data-key][src*="site-assistant.js"]')).pop();
if (!sc) return;
w.__vacademySiteAssistant = true;
var at = function (n) { return sc.getAttribute("data-" + n) || ""; };
var key = at("key"), site = at("site"), pos = /left/.test(at("position")) ? "left" : "right", origin, api, lookApi;
var own = at("launcher") !== "none"; // "none": the page draws its own launcher and calls VacademyAssistant.open
if (!key || !site) return warn("data-key and data-site required");
try {
  origin = new URL(sc.src, L.href).origin;
  var b = new URL(at("api-base") || "https://backend-stage.vacademy.io");
  if (b.protocol !== "https:" && b.hostname !== "localhost") return warn("data-api-base must be https");
  api = b.origin + b.pathname.replace(/\/+$/, "") + "/ai-service/site-assistant/v1/sessions";
  lookApi = api.replace(/sessions$/, "look") + "?site_tag=" + encodeURIComponent(site);
} catch (e) { return warn("bad URL"); }

var SKEY = "vsa:session:" + site, LKEY = "vsa:look:" + site, RKEY = "vsa:reopen:" + site;
var session, frame, btn, busy, open, ready, pending, href = L.href, overflow = null;

function warn(m) { w.console && console.warn("[site-assistant] " + m); }
function fail(e) { warn(e.message); }
function get(s, k) { try { return w[s].getItem(k); } catch (e) { return null; } }
function set(s, k, v) { try { v === null ? w[s].removeItem(k) : w[s].setItem(k, v); } catch (e) {} }
function visitor() {
  var v = get(ls, "vsa:visitor");
  if (!/^[A-Za-z0-9-]{8,64}$/.test(v || "")) {
    try { v = crypto.randomUUID(); } catch (e) { v = "v" + Date.now().toString(36) + Math.random().toString(36).slice(2); }
    set(ls, "vsa:visitor", v);
  }
  return v;
}
function saved() { try { return JSON.parse(get(ls, SKEY) || "null") || {}; } catch (e) { return {}; } }
function resumeId() { var s = saved(); return typeof s.id === "string" && Date.now() - s.at < 432e5 ? s.id : null; }
function page() { return { url: L.href.slice(0, 2000), route: L.pathname, title: (d.title || "").slice(0, 300) }; }
function lang() { return (d.documentElement.lang || "").slice(0, 16); }

function create(resume) {
  var body = { site_tag: site, page: page(), visitor_id: visitor() }, r = resume && resumeId(), utm = {}, any;
  try {
    new URLSearchParams(L.search).forEach(function (v, k) { if (/^utm_[a-z]+$/.test(k) && v) utm[k] = any = v.slice(0, 200); });
  } catch (e) {}
  if (any) body.utm = utm;
  if (lang()) body.locale = lang();
  if (r) body.resume_session_id = r;
  return fetch(api, {
    method: "POST", credentials: "omit", body: JSON.stringify(body),
    headers: { "Content-Type": "application/json", "X-API-Key": key }
  }).then(function (res) {
    if (res.ok) return res.json();
    if (r && /^4/.test(res.status) && !/^(401|403|429)$/.test(res.status)) return create(false); // stale resume id
    throw new Error("session " + res.status);
  }).then(function (s) {
    if (!s || !s.session_id || !s.token) throw new Error("bad session");
    session = s;
    var a = s.assistant || {}, av = httpsUrl(a.avatar_url);
    warmAvatar(av); // downloads while the iframe boots, so the header avatar is already cached
    set(ls, SKEY, JSON.stringify({ id: s.session_id, at: Date.now(), name: a.name, color: a.accent_color, pos: a.position, av: av }));
    if (btn) dress({ name: a.name, color: a.accent_color, pos: a.position, av: av }); // the bubble the chat closes back to
  });
}
function httpsUrl(u) { return typeof u === "string" && /^https:\/\//i.test(u) && u.length < 2e3 ? u : ""; }
function warmAvatar(u) { if (u) new Image().src = u; }

function post(m) {
  if (!frame || !frame.contentWindow) return;
  m.ns = NS;
  frame.contentWindow.postMessage(m, origin);
}
function init() {
  var s = session;
  if (s) post({ type: "init", sid: s.session_id, token: s.token, expires_at: s.expires_at, assistant: s.assistant,
    history: s.history, page: page() });
}
function layout(o) {
  var was = open, full = o && w.innerWidth < 640, st = frame.style, rs = d.documentElement.style;
  open = o;
  // Closed: this page's bubble is the launcher (room for its hover label); the frame shows only the chat.
  st.display = o ? "block" : "none";
  if (btn) btn.style.display = o ? "none" : "";
  st.top = st.left = st.right = st.bottom = "auto";
  if (full) { st.top = st.left = "0"; st.width = st.height = "100%"; }
  else { st.bottom = st[pos] = "12px"; st.width = "400px"; st.height = Math.min(680, w.innerHeight - 24) + "px"; }
  if (full && overflow === null) { overflow = rs.overflow; rs.overflow = "hidden"; }
  if (!full && overflow !== null) { rs.overflow = overflow; overflow = null; }
  post({ type: "layout", fullscreen: full });
  if (was && !o && btn) btn.focus(); // back to the bubble when the chat closes
}
function navigate(url) {
  try {
    var u = new URL(url, L.href);
    if (!/^https?:$/.test(u.protocol) || u.origin !== L.origin) return;
    if (w.innerWidth >= 640) set(ss, RKEY, "1"); // reopen
    L.href = u.href;
  } catch (e) {}
}
function mount() {
  var q = "sid=" + encodeURIComponent(session.session_id) + "&pos=" + pos + "&open=1";
  if (lang()) q += "&lang=" + encodeURIComponent(lang());
  set(ss, RKEY, null);
  frame = d.createElement("iframe");
  frame.src = origin + "/site-assistant-embed?" + q;
  frame.title = (session.assistant || {}).name || "Chat";
  frame.referrerPolicy = "strict-origin";
  frame.style.cssText = "position:fixed;display:none;border:0;margin:0;padding:0;background:transparent;" +
    "color-scheme:normal;z-index:2147483000;max-width:100%;max-height:100%";
  d.body.append(frame);
}
function changed() {
  if (L.href !== href) post({ type: "page", page: page() });
  href = L.href;
}

w.addEventListener("message", function (e) {
  var m = e.data;
  if (!frame || e.origin !== origin || e.source !== frame.contentWindow || !m || m.ns !== NS) return;
  if (m.type === "ready") { ready = true; init(); if (pending != null) { post({ type: "open", prompt: pending }); pending = null; } }
  else if (m.type === "resize") layout(m.open === true);
  else if (m.type === "navigate" && typeof m.url === "string") navigate(m.url);
  else if (m.type === "expired") create(false).then(init, fail);
});
w.addEventListener("resize", function () { if (frame && open) layout(true); });
w.addEventListener("popstate", changed);
w.addEventListener("hashchange", changed);
setInterval(changed, 1500); // SPA nav

// bubble until first open (no session per page view). Look: this chat's saved session, else the public /look reply.
function looks() { try { var l = JSON.parse(get(ls, LKEY) || "null"); return l && typeof l.at == "number" ? l : null; } catch (e) { return null; } }
function rgba(c, a) {
  c = c.slice(1);
  if (c.length < 6) c = c.replace(/./g, "$&$&");
  var n = parseInt(c.slice(0, 6), 16);
  return "rgba(" + (n >> 16) + "," + (n >> 8 & 255) + "," + (n & 255) + "," + a + ")";
}
function css() {
  if (d.getElementById("vsa-css")) return;
  var st = d.createElement("style");
  st.id = "vsa-css";
  // Extras only (halo, dot, hover label, motion): the basic look is set inline (CSSOM), which a strict CSP
  // that blocks this sheet still allows, so such a site keeps the plain bubble it had.
  st.textContent = "button.vsa-b{transition:transform .2s,box-shadow .2s,opacity .3s;font:600 14px/1.2 system-ui,sans-serif}" +
    "button.vsa-b:hover,button.vsa-b:focus-visible{transform:scale(1.06);box-shadow:0 8px 24px #0004!important}" +
    "button.vsa-b:focus-visible{outline:2px solid var(--vsa-c);outline-offset:6px}" +
    ".vsa-h{inset:-11px;border-radius:50%;background:var(--vsa-r);opacity:.5;animation:vsa-k 2.4s ease-in-out infinite}" +
    ".vsa-d{top:0;right:0;width:12px;height:12px;border-radius:50%;background:#ef4444;box-shadow:0 0 0 2px #fff}" +
    ".vsa-t{top:50%;right:calc(100% + 18px);transform:translate(8px,-50%);padding:8px 14px;border-radius:999px;" +
    "background:#fff;color:#1f2937;box-shadow:0 4px 16px #0002;transition:opacity .2s,transform .2s}" +
    "button.vsa-b[data-side=left] .vsa-t{right:auto;left:calc(100% + 18px);transform:translate(-8px,-50%)}" +
    "button.vsa-b:hover .vsa-t,button.vsa-b:focus-visible .vsa-t{opacity:1!important;transform:translate(0,-50%)}" +
    "@keyframes vsa-k{50%{transform:scale(1.1);opacity:.2}}" +
    "@media (prefers-reduced-motion:reduce){button.vsa-b,.vsa-t{transition:none}.vsa-h{animation:none}}";
  d.head.append(st);
}
function dress(s, done) {
  var p = /left|right/.exec(s.pos || ""), av = httpsUrl(s.av), c = /^#[0-9a-f]{3,8}$/i.test(s.color) ? s.color : "#2563eb",
    n = String(s.name || "").slice(0, 80), side = p ? p[0] : pos;
  btn.setAttribute("aria-label", "Chat with " + (n || "us"));
  btn.lastChild.textContent = n || "Chat with us";
  btn.style.left = btn.style.right = "";
  btn.style[side] = "24px";
  btn.setAttribute("data-side", side);
  btn.style.setProperty("--vsa-c", c);
  btn.style.setProperty("--vsa-r", rgba(c, .3));
  var f = btn.children[1];
  if (f.querySelector("img")) f.style.borderColor = rgba(c, .3); // a face already up keeps its white disc
  else f.style.background = c;
  if (!av) return done && done();
  var im = new Image(); // face on the bubble once loaded, chat icon until then
  im.onload = function () {
    if (!btn) return;
    im.alt = "";
    im.style.cssText = "width:100%;height:100%;object-fit:cover";
    f.textContent = "";
    f.append(im);
    f.style.background = "#fff"; // a white face in a tinted ring; no accent disc behind a transparent picture
    f.style.border = "3px solid " + rgba(c, .3);
    done && done();
  };
  im.onerror = done || null;
  im.src = av;
}
function launcher() {
  if (!own) return;
  var s = saved(), l = s.id ? null : looks();
  css();
  btn = d.createElement("button");
  btn.type = "button";
  btn.className = "vsa-b";
  btn.innerHTML = '<span class="vsa-h"></span><span class="vsa-f"><svg viewBox="0 0 24 24" width="28" height="28" fill="none" ' +
    'stroke="#fff" stroke-width="2"><path d="M4 5h16v11H9l-5 4z"/></svg></span><span class="vsa-d"></span><span class="vsa-t" aria-hidden="true"></span>';
  var k = btn.children;
  btn.style.cssText = "position:fixed;bottom:24px;z-index:2147483000;width:56px;height:56px;padding:0;border:0;" +
    "border-radius:50%;background:none;cursor:pointer;box-shadow:0 4px 16px #0003";
  k[0].style.cssText = k[2].style.cssText = "position:absolute;pointer-events:none";
  k[1].style.cssText = "position:relative;display:grid;place-items:center;box-sizing:border-box;width:100%;height:100%;" +
    "border-radius:50%;overflow:hidden";
  k[3].style.cssText = "position:absolute;opacity:0;pointer-events:none;white-space:nowrap";
  btn.onclick = function () { chat(); };
  dress(s.id ? s : l || {});
  d.body.append(btn);
  // first visit: ask once for the bubble's look (a day; an hour after a failure), then the face is there from the next page on
  if (!s.id && (!l || Date.now() - l.at > (l.name || l.av ? 864e5 : 36e5))) {
    // Nothing saved to dress it with yet: keep it hidden until its name and face are in (1.5 s at most), not a generic bubble.
    var b = btn, show = function () { b.style.visibility = b.style.opacity = ""; };
    if (!l || !(l.name || l.av)) { b.style.visibility = "hidden"; b.style.opacity = "0"; setTimeout(show, 1500); }
    fetch(lookApi, { credentials: "omit", headers: { "X-API-Key": key } }).then(function (r) {
      if (!r.ok) throw 0;
      return r.json();
    }).then(function (j) {
      var v = { at: Date.now(), name: j.name, color: j.accent_color, pos: j.position, av: httpsUrl(j.avatar_url) };
      set(ls, LKEY, JSON.stringify(v));
      if (btn && !frame) dress(v, show);
      else show();
    }, function () { set(ls, LKEY, JSON.stringify({ at: Date.now() })); show(); });
  }
}
function start() {
  if (busy || frame) return;
  busy = true;
  create(true).then(mount, function (e) { busy = false; pending = null; fail(e); }); // a failed start drops its prompt
}
// Open the chat (bubble click or the page's own button); a prompt is sent as the visitor's message.
function chat(prompt) {
  var p = typeof prompt === "string" ? prompt.trim().slice(0, 1000) : "";
  if (frame && ready) post({ type: "open", prompt: p });
  else { if (p || pending == null) pending = p; start(); }
}
w.VacademyAssistant = { open: function (o) { chat(o && o.prompt); } };
function boot() {
  launcher();
  if (get(ss, RKEY) == "1") start(); // after "Take me there"
}
if (d.readyState === "loading") d.addEventListener("DOMContentLoaded", boot);
else boot();
})();
