/**
 * Our own small chart drawer. It answers the calls some Virtual Labs simulations make to CanvasJS, Highcharts and Google Charts.
 * Written from how the simulations use them; it holds no code of those products, which may not be carried along or used for free here.
 */
(function () {
  var COLOURS = ['#3949ab', '#d9480f', '#2b8a3e', '#c2255c', '#0b7285', '#e67700', '#6741d9', '#495057'];
  var num = function (v) { return v instanceof Date ? v.getTime() : typeof v === 'number' ? v : v === null || v === undefined || v === '' ? NaN : +v; };
  function step(span, n) { var r = span / Math.max(1, n), p = Math.pow(10, Math.floor(Math.log10(r))), f = r / p; return (f < 1.5 ? 1 : f < 3.5 ? 2 : f < 7.5 ? 5 : 10) * p; }
  function say(v, s) { if (!isFinite(v)) return ''; var a = Math.abs(v); if (a && (a >= 1e7 || a < 1e-4)) return v.toExponential(1); var d = Math.max(0, Math.min(8, -Math.floor(Math.log10(s || 1) + 1e-9))); return v.toFixed(d); }
  function holder(o, chart) { return { options: o, get: function (k) { return k in this && typeof this[k] !== 'function' ? this[k] : o[k]; }, set: function (k, v, draw) { o[k] = v; if (draw !== false) chart.render(); }, addTo: function (k, v, i, draw) { var l = o[k] = o[k] || []; l.splice(i === undefined || i === null ? l.length : i, 0, v); if (draw !== false) chart.render(); }, remove: function () {} }; }
  function Chart(place, options) {
    this.container = typeof place === 'string' ? document.getElementById(place.replace(/^#/, '')) : place && place.jquery ? place[0] : place;
    this.options = options || {}; this.data = []; this.axisX = []; this.axisY = []; this.axisX2 = []; this.axisY2 = [];
  }
  var list = function (a) { return Array.isArray(a) ? a : [a || {}]; };
  Chart.prototype = {
    set: function (k, v, draw) { this.options[k] = v; if (draw !== false) this.render(); }, get: function (k) { return this.options[k]; },
    addTo: function (k, v, i, draw) { var l = this.options[k] = this.options[k] || []; l.splice(i === undefined || i === null ? l.length : i, 0, v); if (draw !== false) this.render(); },
    destroy: function () { if (this.box) this.box.remove(); this.box = null; }, exportChart: function () {}, print: function () {}, showTooltip: function () {}, hideTooltip: function () {},
    render: function () {
      var me = this, o = this.options, el = this.container; if (!el) return;
      o.data = o.data || [];
      var w = o.width || el.clientWidth || 500, h = o.height || el.clientHeight || 400, dpr = window.devicePixelRatio || 1;
      if (!this.box || this.box.parentNode !== el) { el.replaceChildren(); this.box = document.createElement('div'); this.box.className = 'canvasjs-chart-container'; this.box.style.cssText = 'position:relative;text-align:left;width:100%'; this.cv = document.createElement('canvas'); this.cv.className = 'canvasjs-chart-canvas'; this.tip = document.createElement('div'); this.tip.style.cssText = 'position:absolute;display:none;pointer-events:none;background:#fff;border:1px solid #9ca3af;border-radius:4px;padding:4px 8px;font:13px system-ui,sans-serif;color:#111;white-space:nowrap;z-index:5'; this.box.append(this.cv, this.tip); el.append(this.box); this.cv.onmousemove = function (e) { me.hover(e); }; this.cv.onmouseleave = function () { me.tip.style.display = 'none'; }; }
      var cv = this.cv, c = cv.getContext('2d'); cv.width = w * dpr; cv.height = h * dpr; cv.style.width = w + 'px'; cv.style.height = h + 'px'; c.setTransform(dpr, 0, 0, dpr, 0, 0);
      c.fillStyle = o.backgroundColor || '#fff'; c.fillRect(0, 0, w, h);
      var text = function (s, x, y, size, align, colour, turn, bold) { c.save(); c.translate(x, y); if (turn) c.rotate(turn); c.fillStyle = colour || '#374151'; c.textAlign = align || 'center'; c.textBaseline = 'middle'; c.font = (bold ? '600 ' : '') + size + 'px system-ui,sans-serif'; c.fillText(String(s), 0, 0); c.restore(); };
      var top = 10, T = [].concat(o.title || [], o.subtitles || []).filter(function (t) { return t && t.text; });
      T.forEach(function (t, i) { var z = Math.min(i ? 16 : 22, t.fontSize || (i ? 14 : 20)); text(t.text, w / 2, top + z / 2, z, 'center', t.fontColor, 0, !i); top += z + 8; });
      var S = o.data.map(function (d, i) { return { d: d, type: String(d.type || 'column'), colour: d.color || d.lineColor || COLOURS[i % COLOURS.length], pts: (d.dataPoints || []), name: d.name || d.legendText || 'Series ' + (i + 1) }; }).filter(function (s) { return s.d.visible !== false; });
      this.data = o.data.map(function (d) { var x = holder(d, me); x.dataPoints = d.dataPoints || (d.dataPoints = []); x.name = d.name; x.type = d.type; return x; });
      this.axisX = list(o.axisX).map(function (a) { return holder(a, me); }); this.axisY = list(o.axisY).map(function (a) { return holder(a, me); }); this.axisY2 = list(o.axisY2).map(function (a) { return holder(a, me); });
      this.hot = [];
      var keys = S.filter(function (s) { return s.d.showInLegend; }), bottom = h - 8;
      if (/^(pie|doughnut|funnel|pyramid)$/.test((S[0] || {}).type)) {
        var P = S[0].pts, sum = P.reduce(function (n, p) { return n + (num(p.y) || 0); }, 0) || 1, R = Math.max(10, Math.min(w, bottom - top) / 2 - 34), cx = w / 2, cy = (top + bottom) / 2, a = -Math.PI / 2;
        P.forEach(function (p, i) { var b = a + (num(p.y) || 0) / sum * 2 * Math.PI, m = (a + b) / 2; c.beginPath(); c.moveTo(cx, cy); c.arc(cx, cy, R, a, b); c.closePath(); c.fillStyle = p.color || COLOURS[i % COLOURS.length]; c.fill(); text(p.label || p.name || p.indexLabel || say(num(p.y), 0.1), cx + Math.cos(m) * (R + 14), cy + Math.sin(m) * (R + 14), 12, Math.cos(m) < 0 ? 'right' : 'left'); a = b; });
        if (S[0].type === 'doughnut') { c.beginPath(); c.arc(cx, cy, R * 0.55, 0, 7); c.fillStyle = o.backgroundColor || '#fff'; c.fill(); }
        return this;
      }
      if (keys.length) { bottom -= 18; var at = w / 2 - keys.reduce(function (n, s) { c.font = '13px system-ui'; return n + c.measureText(s.name).width + 34; }, 0) / 2; keys.forEach(function (s) { c.fillStyle = s.colour; c.fillRect(at, bottom + 5, 14, 8); text(s.name, at + 19, bottom + 9, 13, 'left'); c.font = '13px system-ui'; at += c.measureText(s.name).width + 34; }); }
      var X = list(o.axisX)[0] || {}, Y = list(o.axisY)[0] || {}, Y2 = list(o.axisY2)[0] || {}, flat = S.some(function (s) { return /bar/i.test(s.type); }), bars = S.filter(function (s) { return /column|bar/i.test(s.type); });
      S.forEach(function (s) { s.q = s.pts.map(function (p, i) { var x = num(p.x); return { p: p, x: isNaN(x) ? i : x, y: Array.isArray(p.y) ? num(p.y[p.y.length - 1]) : num(p.y), lo: Array.isArray(p.y) ? num(p.y[0]) : 0 }; }); });
      if (S.some(function (s) { return /stacked/i.test(s.type); })) { var base = {}; S.forEach(function (s) { if (/stacked/i.test(s.type)) s.q.forEach(function (q) { q.lo = base[q.x] || 0; q.y = base[q.x] = q.lo + (q.y || 0); }); }); }
      var named = {}; S.forEach(function (s) { s.q.forEach(function (q) { if (q.p.label !== undefined) named[q.x] = q.p.label; }); });
      var range = function (A, get, pad, zero) { var v = []; S.forEach(function (s) { if (A.only && !A.only(s)) return; s.q.forEach(function (q) { get(q, s).forEach(function (n) { if (isFinite(n)) v.push(n); }); }); }); var a = v.length ? v.reduce(function (x, y) { return Math.min(x, y); }) : 0, b = v.length ? v.reduce(function (x, y) { return Math.max(x, y); }) : 10; if (zero && a > 0) a = 0; if (zero && b < 0) b = 0; if (a === b) { a -= 1; b += 1; } var m = (b - a) * pad, lo = A.o.viewportMinimum !== undefined && A.o.viewportMinimum !== null ? A.o.viewportMinimum : A.o.minimum, hi = A.o.viewportMaximum !== undefined && A.o.viewportMaximum !== null ? A.o.viewportMaximum : A.o.maximum; return [lo !== undefined && lo !== null ? num(lo) : zero && a === 0 ? 0 : a - m, hi !== undefined && hi !== null ? num(hi) : b + m]; };
      var ys = function (q, s) { return /range|column|bar|area/i.test(s.type) && q.lo ? [q.lo, q.y] : [q.y]; }, right = function (s) { return s.d.axisYType === 'secondary'; }, hasRight = S.some(right);
      var rx = range({ o: X }, function (q) { return [q.x]; }, bars.length || X.logarithmic ? 0 : 0.02), zero = bars.length || S.some(function (s) { return /area/i.test(s.type); }) || Y.includeZero === true;
      if (bars.length) { if (X.minimum === undefined) rx[0] -= 0.6; if (X.maximum === undefined) rx[1] += 0.6; }
      var ry = range({ o: Y, only: function (s) { return !right(s); } }, ys, 0.06, zero), r2 = hasRight ? range({ o: Y2, only: right }, ys, 0.06, zero) : ry;
      var L = 58 + (Y.title ? 18 : 0), B = bottom - 24 - (X.title ? 20 : 0), R_ = w - 16 - (hasRight ? 50 + (Y2.title ? 16 : 0) : 0), Tp = top + 4; if (flat) L = 90;
      var logX = X.logarithmic && rx[0] > 0, logY = Y.logarithmic && ry[1] > 0; if (logY && ry[0] <= 0) ry[0] = ry[1] / 1e4; var f = function (v, r, l) { return l ? (Math.log10(v) - Math.log10(r[0])) / (Math.log10(r[1]) - Math.log10(r[0])) : (v - r[0]) / (r[1] - r[0]); };
      var px = function (q, s) { var r = right(s) ? r2 : ry; return flat ? [L + f(q.y, r) * (R_ - L), Tp + f(q.x, rx) * (B - Tp)] : [L + f(q.x, rx, logX) * (R_ - L), B - f(q.y, r, logY) * (B - Tp)]; };
      var ticks = function (r, A, room, l) { var out = [], v; if (l) { for (v = Math.ceil(Math.log10(r[0])); v <= Math.log10(r[1]) + 1e-9; v++) out.push(Math.pow(10, v)); return [out, 1]; } var s = A.interval && A.interval > 0 && (r[1] - r[0]) / A.interval < 60 ? +A.interval : step(r[1] - r[0], room); for (v = Math.ceil(r[0] / s - 1e-9) * s; v <= r[1] + s * 1e-6; v += s) out.push(Math.abs(v) < s * 1e-6 ? 0 : v); return [out, s]; };
      c.lineWidth = 1; var names = Object.keys(named), tx = names.length && names.length <= 40 ? [names.map(Number), 1] : ticks(rx, X, (flat ? B - Tp : R_ - L) / 80, logX), ty = ticks(ry, Y, (flat ? R_ - L : B - Tp) / 45, logY), dates = S.some(function (s) { return s.pts.some(function (p) { return p.x instanceof Date; }); });
      ty[0].forEach(function (v) { var z = f(v, ry, logY); if (z < -0.001 || z > 1.001) return; c.strokeStyle = Y.gridColor || '#e5e7eb'; c.beginPath(); if (flat) { c.moveTo(L + z * (R_ - L), Tp); c.lineTo(L + z * (R_ - L), B); } else { c.moveTo(L, B - z * (B - Tp)); c.lineTo(R_, B - z * (B - Tp)); } if (Y.gridThickness !== 0) c.stroke(); var t = (Y.prefix || '') + say(v, ty[1]) + (Y.suffix || ''); flat ? text(t, L + z * (R_ - L), B + 13, 12) : text(t, L - 7, B - z * (B - Tp), 12, 'right'); });
      if (hasRight) { var t2 = ticks(r2, Y2, (B - Tp) / 45); t2[0].forEach(function (v) { text(say(v, t2[1]), R_ + 7, B - f(v, r2) * (B - Tp), 12, 'left'); }); if (Y2.title) text(Y2.title, w - 12, (Tp + B) / 2, 13, 'center', 0, Math.PI / 2); }
      tx[0].forEach(function (v) { var z = f(v, rx, logX); if (z < -0.001 || z > 1.001) return; var t = named[v] !== undefined ? named[v] : dates ? new Date(v).toLocaleDateString() : (X.prefix || '') + say(v, tx[1]) + (X.suffix || ''); if (flat) text(t, L - 7, Tp + z * (B - Tp), 12, 'right'); else { if (X.gridThickness) { c.strokeStyle = '#e5e7eb'; c.beginPath(); c.moveTo(L + z * (R_ - L), Tp); c.lineTo(L + z * (R_ - L), B); c.stroke(); } text(t, L + z * (R_ - L), B + 13, 12); } });
      c.strokeStyle = '#6b7280'; c.beginPath(); c.moveTo(L, Tp); c.lineTo(L, B); c.lineTo(R_, B); c.stroke(); var xt = flat ? Y.title : X.title, yt = flat ? X.title : Y.title; if (xt) text(xt, (L + R_) / 2, B + 32, 13); if (yt) text(yt, 12, (Tp + B) / 2, 13, 'center', 0, -Math.PI / 2);
      c.save(); c.beginPath(); c.rect(L - 4, Tp - 4, R_ - L + 8, B - Tp + 8); c.clip();
      var slots = bars.filter(function (s) { return !/stacked/i.test(s.type); }).length || 1, count = bars.reduce(function (n, s) { return Math.max(n, s.q.length); }, 1), wide = Math.max(2, Math.min(60, (flat ? B - Tp : R_ - L) / (rx[1] - rx[0] || count) * 0.7 / slots));
      S.forEach(function (s) {
        var d = s.d, Q = s.q.map(function (q) { var z = px(q, s); if (isFinite(z[0]) && isFinite(z[1])) me.hot.push([z[0], z[1], s, q]); return z; }), low = s.q.map(function (q) { return px({ x: q.x, y: q.lo || Math.max(0, (right(s) ? r2 : ry)[0]) }, s); });
        c.strokeStyle = c.fillStyle = s.colour; c.lineWidth = d.lineThickness || 2; c.setLineDash(/dash/i.test(d.lineDashType || '') ? [7, 4] : /dot/i.test(d.lineDashType || '') ? [2, 3] : []);
        if (/column|bar/i.test(s.type)) { var i0 = /stacked/i.test(s.type) ? 0 : bars.indexOf(s) - (slots - 1) / 2; Q.forEach(function (z, i) { c.fillStyle = s.pts[i].color || s.colour; flat ? c.fillRect(Math.min(low[i][0], z[0]), z[1] + i0 * wide - wide / 2, Math.abs(z[0] - low[i][0]), wide) : c.fillRect(z[0] + i0 * wide - wide / 2, Math.min(z[1], low[i][1]), wide, Math.abs(low[i][1] - z[1])); }); return; }
        if (/scatter|bubble/i.test(s.type)) { Q.forEach(function (z, i) { if (!isFinite(z[1])) return; c.beginPath(); c.arc(z[0], z[1], s.pts[i].markerSize / 2 || d.markerSize / 2 || 4, 0, 7); c.fillStyle = s.pts[i].color || s.colour; c.fill(); }); return; }
        var path = function (Z, go) { var pen = !!go; Z.forEach(function (z, i) { if (!isFinite(z[0]) || !isFinite(z[1])) { pen = false; return; } if (!pen) { c.moveTo(z[0], z[1]); pen = true; return; } var a = Z[i - 1] || z; if (/step/i.test(s.type)) { c.lineTo(z[0], a[1]); c.lineTo(z[0], z[1]); } else if (/spline/i.test(s.type) && Z.length < 400) { var n = Z[i + 1] || z, b = Z[i - 2] || a; c.bezierCurveTo(a[0] + (z[0] - b[0]) / 6, a[1] + (z[1] - b[1]) / 6, z[0] - (n[0] - a[0]) / 6, z[1] - (n[1] - a[1]) / 6, z[0], z[1]); } else c.lineTo(z[0], z[1]); }); };
        if (/area/i.test(s.type) && Q.length) { c.globalAlpha = d.fillOpacity || 0.4; c.beginPath(); path(Q); low.slice().reverse().forEach(function (z) { c.lineTo(z[0], z[1]); }); c.closePath(); c.fill(); c.globalAlpha = 1; }
        c.beginPath(); path(Q); c.stroke(); c.setLineDash([]);
        if (d.markerType !== 'none' && d.markerSize !== 0 && Q.length <= 60) Q.forEach(function (z) { if (!isFinite(z[1])) return; c.beginPath(); c.arc(z[0], z[1], (d.markerSize || 6) / 2, 0, 7); c.fill(); });
        s.pts.forEach(function (p, i) { if (p.indexLabel) text(p.indexLabel, Q[i][0], Q[i][1] - 11, 12); });
      });
      c.restore(); return this;
    },
    hover: function (e) {
      var r = this.cv.getBoundingClientRect(), k = this.cv.offsetWidth / r.width, x = (e.clientX - r.left) * k, y = (e.clientY - r.top) * k, best = null, far = 900;
      (this.hot || []).forEach(function (p) { var d = (p[0] - x) * (p[0] - x) + (p[1] - y) * (p[1] - y); if (d < far) { far = d; best = p; } });
      if (!best) { this.tip.style.display = 'none'; return; }
      var q = best[3].p, round = function (v) { return typeof v === 'number' ? +v.toPrecision(5) : v; }; this.tip.textContent = (best[2].d.name ? best[2].name + ': ' : '') + (q.label !== undefined ? q.label : q.x instanceof Date ? q.x.toLocaleString() : round(best[3].x)) + ', ' + [].concat(q.y).map(round).join(' to ');
      this.tip.style.display = 'block'; this.tip.style.left = Math.max(0, Math.min(this.cv.offsetWidth - this.tip.offsetWidth - 4, best[0] + 10)) + 'px'; this.tip.style.top = Math.max(0, best[1] - 34) + 'px';
    },
  };
  window.CanvasJS = { Chart: Chart, addColorSet: function () {}, addCultureInfo: function () {}, formatNumber: function (v) { return String(v); }, formatDate: function (d) { return new Date(d).toLocaleDateString(); } };
  var $ = window.jQuery; if ($ && $.fn && !$.fn.CanvasJSChart) $.fn.CanvasJSChart = function (o) { if (!o) return this.data('chart'); return this.each(function () { var c = new Chart(this, o); $(this).data('chart', c).data('canvasjsChart', c); c.render(); }); };

  // ---------- calls written for Highcharts ----------
  var plain = function (t) { return t === null || t === undefined ? undefined : String(t).replace(/<[^>]+>/g, ''); }, first = function (a) { return Array.isArray(a) ? a[0] || {} : a || {}; };
  function High(place, o, ready) {
    if (typeof place === 'object' && !place.nodeType && !place.jquery) { ready = o; o = place; place = (o.chart || {}).renderTo; }
    var me = this; o = this.options = o || {}; o.series = o.series || []; o.chart = o.chart || {};
    this.renderTo = typeof place === 'string' ? document.getElementById(place) : place && place.jquery ? place[0] : place; this.container = this.renderTo;
    var axis = function (key) { return (Array.isArray(o[key]) ? o[key] : [o[key] = o[key] || {}]).map(function (a) { return { options: a, categories: a.categories, setExtremes: function (lo, hi) { a.min = lo; a.max = hi; me.redraw(); }, setCategories: function (c) { a.categories = this.categories = c; me.redraw(); }, setTitle: function (t) { a.title = t; me.redraw(); }, update: function (u) { Object.assign(a, u); me.redraw(); }, getExtremes: function () { var v = (me.inner.axisX[0] || {}).options || {}; return { min: a.min === undefined ? v.minimum : a.min, max: a.max === undefined ? v.maximum : a.max }; }, addPlotLine: function () {}, removePlotLine: function () {} }; }); };
    this.xAxis = axis('xAxis'); this.yAxis = axis('yAxis'); this.wrap();
    if (this.renderTo) { this.inner = new Chart(this.renderTo, {}); this.redraw(); if (window.jQuery) window.jQuery(this.renderTo).data('highcharts', this); }
    if (o.chart.events && o.chart.events.load) setTimeout(function () { o.chart.events.load.call(me); }, 0);
    if (typeof ready === 'function') ready(this);
  }
  High.prototype = {
    wrap: function () { var me = this; this.series = this.options.series.map(function (s) { s.data = s.data || []; return { options: s, name: s.name, data: s.data, points: s.data, get visible() { return s.visible !== false; }, setData: function (d, draw) { s.data = this.data = this.points = d || []; if (draw !== false) me.redraw(); }, addPoint: function (p, draw, shift) { s.data.push(p); if (shift) s.data.shift(); if (draw !== false) me.redraw(); }, update: function (u, draw) { Object.assign(s, u); if (draw !== false) me.redraw(); }, remove: function () { me.options.series.splice(me.options.series.indexOf(s), 1); me.wrap(); me.redraw(); }, show: function () { s.visible = true; me.redraw(); }, hide: function () { s.visible = false; me.redraw(); } }; }); },
    addSeries: function (s, draw) { this.options.series.push(s); this.wrap(); if (draw !== false) this.redraw(); return this.series[this.series.length - 1]; },
    setTitle: function (t, u) { if (t) this.options.title = Object.assign({}, this.options.title, t); if (u) this.options.subtitle = u; this.redraw(); },
    setSize: function (w, h) { if (w) this.options.chart.width = w; if (h) this.options.chart.height = h; this.redraw(); },
    update: function (u) { var o = this.options; Object.keys(u || {}).forEach(function (k) { if (k === 'series') [].concat(u.series).forEach(function (s, i) { o.series[i] = Object.assign(o.series[i] || {}, s); }); else o[k] = Object.assign({}, first(o[k]), first(u[k])); }); this.wrap(); this.redraw(); },
    reflow: function () { this.redraw(); }, destroy: function () { if (this.inner) this.inner.destroy(); }, showLoading: function () {}, hideLoading: function () {}, getSVG: function () { return ''; }, exportChart: function () {}, print: function () {}, get: function (id) { return this.series.filter(function (s) { return s.options.id === id; })[0]; },
    redraw: function () {
      if (!this.inner) return;
      var o = this.options, x = first(o.xAxis), all = o.yAxis ? [].concat(o.yAxis) : [{}], kind = o.chart.type || o.chart.defaultSeriesType || 'line', cats = x.categories, polar = /^pie$/.test(kind) || o.series.some(function (s) { return s.type === 'pie'; });
      var ax = function (a) { return { title: plain(a.title && a.title.text), minimum: a.min === null ? undefined : a.min, maximum: a.max === null ? undefined : a.max, interval: a.tickInterval, logarithmic: a.type === 'logarithmic', gridThickness: a.gridLineWidth, gridColor: typeof a.gridLineColor === 'string' ? a.gridLineColor : undefined }; };
      var plot = o.plotOptions || {}, names = { areaspline: 'splineArea', area: 'area', column: 'column', bar: 'bar', spline: 'spline', line: 'line', scatter: 'scatter', bubble: 'bubble', pie: 'pie', columnrange: 'rangeColumn', arearange: 'rangeArea' };
      this.inner.options = {
        width: o.chart.width, height: o.chart.height, backgroundColor: typeof o.chart.backgroundColor === 'string' && o.chart.backgroundColor !== 'transparent' ? o.chart.backgroundColor : undefined,
        title: o.title && o.title.text ? { text: plain(o.title.text) } : undefined, subtitles: o.subtitle && o.subtitle.text ? [{ text: plain(o.subtitle.text) }] : [],
        axisX: ax(x), axisY: ax(all[0] || {}), axisY2: ax(all[1] || {}),
        data: o.series.map(function (s) {
          var t = s.type || kind, set = Object.assign({}, plot.series, plot[t], s), mark = set.marker || {}, start = set.pointStart || 0, gap = set.pointInterval || 1, stack = set.stacking && /^(area|column|bar)$/.test(t);
          return { type: stack ? 'stacked' + t[0].toUpperCase() + t.slice(1) : names[t] || 'line', name: plain(s.name), color: typeof s.color === 'string' ? s.color : undefined, visible: s.visible !== false, showInLegend: !polar && !(o.legend && o.legend.enabled === false) && set.showInLegend !== false && !!s.name, lineThickness: set.lineWidth, lineDashType: set.dashStyle, axisYType: s.yAxis ? 'secondary' : 'primary', markerType: mark.enabled === false && t !== 'scatter' ? 'none' : undefined, markerSize: mark.radius ? mark.radius * 2 : undefined,
            dataPoints: (s.data || []).map(function (p, i) { var q = p && typeof p === 'object' && !Array.isArray(p) ? { x: p.x, y: p.low !== undefined ? [p.low, p.high] : p.y, name: p.name, color: p.color } : Array.isArray(p) ? (typeof p[0] === 'string' ? { label: p[0], y: p[1] } : { x: p[0], y: p.length > 2 && /range/.test(t) ? [p[1], p[2]] : p[1] }) : { y: p }; if (q.x === undefined) q.x = start + i * gap; if (polar) q.label = q.label || q.name; else if (cats && cats[q.x] !== undefined) q.label = plain(cats[q.x]); if (x.type === 'datetime') q.x = new Date(q.x); return q; }) };
        }),
      };
      this.inner.render(); if (o.chart.events && o.chart.events.redraw) o.chart.events.redraw.call(this);
    },
  };
  var make = function (a, b, c) { return new High(a, b, c); };
  window.Highcharts = { Chart: High, StockChart: High, chart: make, stockChart: make, charts: [], theme: {}, setOptions: function () { return {}; }, getOptions: function () { return { colors: COLOURS, plotOptions: {} }; }, numberFormat: function (v, d) { return Number(v).toFixed(d || 0); }, dateFormat: function (f, t) { return new Date(t).toLocaleString(); }, color: function (c) { var k = { brighten: function () { return k; }, setOpacity: function () { return k; }, get: function () { return c; } }; return k; }, Color: function (c) { return window.Highcharts.color(c); }, map: function (l, f) { return [].map.call(l, f); }, each: function (l, f) { [].forEach.call(l, f); }, merge: function () { return Object.assign.apply(null, [{}].concat([].slice.call(arguments))); }, svg: true, addEvent: function () {}, wrap: function () {} };
  if ($ && $.fn && !$.fn.highcharts) $.fn.highcharts = function (o) { if (!o || typeof o === 'string') return this.data('highcharts'); return this.each(function () { new High(this, o); }); };

  // ---------- calls written for Google Charts ----------
  function Table(cols, rows) { this.cols = cols || []; this.rows = rows || []; }
  var cell = function (v) { return v && typeof v === 'object' && 'v' in v && !(v instanceof Date) ? v.v : v; };
  Table.prototype = {
    addColumn: function (t, label) { this.cols.push(typeof t === 'object' ? { type: t.type, label: t.label, role: t.role } : { type: t, label: label }); this.rows.forEach(function (r) { r.push(null); }); return this.cols.length - 1; },
    addRow: function (r) { this.rows.push((r || this.cols.map(function () { return null; })).map(cell)); return this.rows.length - 1; }, addRows: function (r) { var me = this; if (typeof r === 'number') { while (r-- > 0) me.addRow(); } else r.forEach(function (x) { me.addRow(x); }); return this.rows.length - 1; },
    insertColumn: function (i, t, l) { this.cols.splice(i, 0, { type: t, label: l }); this.rows.forEach(function (r) { r.splice(i, 0, null); }); }, removeColumn: function (i) { this.cols.splice(i, 1); this.rows.forEach(function (r) { r.splice(i, 1); }); },
    setValue: function (r, c, v) { this.rows[r][c] = cell(v); }, setCell: function (r, c, v) { this.rows[r][c] = cell(v); }, getValue: function (r, c) { return this.rows[r][c]; }, getFormattedValue: function (r, c) { return String(this.rows[r][c]); }, getNumberOfRows: function () { return this.rows.length; }, getNumberOfColumns: function () { return this.cols.length; }, getColumnLabel: function (i) { return this.cols[i].label; }, setColumnLabel: function (i, l) { this.cols[i].label = l; },
    removeRow: function (i) { this.rows.splice(i, 1); }, removeRows: function (i, n) { this.rows.splice(i, n); }, sort: function (k) { var c = typeof k === 'object' ? k.column || 0 : k; this.rows.sort(function (a, b) { return a[c] - b[c]; }); }, clone: function () { return new Table(this.cols.slice(), this.rows.map(function (r) { return r.slice(); })); }, setColumns: function (l) { var t = this; var k = l.filter(function (i) { return typeof i === 'number'; }); var rows = t.rows.map(function (r) { return k.map(function (i) { return r[i]; }); }); t.cols = k.map(function (i) { return t.cols[i]; }); t.rows = rows; },
  };
  var heard = [];
  function google(type) {
    var G = function (el) { this.el = el; };
    G.prototype = { draw: function (t, o) {
      o = o || {}; var h = o.hAxis || {}, v = o.vAxis || first(o.vAxes) || {}, ser = o.series || {}, me = this, win = function (a) { return a.viewWindow || { min: a.minValue, max: a.maxValue }; }, words_ = t.rows.length && typeof t.rows[0][0] === 'string';
      var cols = t.cols.map(function (c, i) { return i; }).slice(1).filter(function (i) { return !t.cols[i].role; });
      var ax = function (a) { return { title: a.title, minimum: win(a).min, maximum: win(a).max, logarithmic: a.logScale }; };
      if (!this.c) this.c = new Chart(this.el, {});
      this.c.options = { width: parseInt(o.width) || undefined, height: parseInt(o.height) || undefined, title: o.title ? { text: o.title } : undefined, axisX: ax(type === 'bar' ? v : h), axisY: ax(type === 'bar' ? h : v),
        data: cols.map(function (i, n) { var s = ser[n] || {}, k = { line: 'line', bars: 'column', area: 'area', scatter: 'scatter' }[s.type] || type; if (k === 'line' && (o.curveType === 'function' || s.curveType === 'function')) k = 'spline'; return { type: o.isStacked && /^(column|bar|area)$/.test(k) ? 'stacked' + k[0].toUpperCase() + k.slice(1) : k, name: t.cols[i].label || undefined, color: s.color || (o.colors || [])[n], showInLegend: !!t.cols[i].label && o.legend !== 'none' && !(o.legend && o.legend.position === 'none') && type !== 'pie', lineThickness: s.lineWidth || o.lineWidth || undefined, markerType: !/scatter/.test(k) && !(s.pointSize || o.pointSize) ? 'none' : undefined, markerSize: s.pointSize || o.pointSize, axisYType: s.targetAxisIndex ? 'secondary' : 'primary', dataPoints: t.rows.map(function (r, j) { return words_ ? { label: r[0], x: j, y: r[i] } : { x: r[0], y: r[i] }; }).filter(function (p) { return p.y !== null && p.y !== undefined; }) }; }) };
      this.c.render(); heard.forEach(function (l) { if (l[0] === me && l[1] === 'ready') setTimeout(l[2], 0); });
    }, clearChart: function () { if (this.c) this.c.destroy(); }, getImageURI: function () { return this.c && this.c.cv ? this.c.cv.toDataURL() : ''; }, getSelection: function () { return []; }, setSelection: function () {}, getContainer: function () { return this.el; } };
    return G;
  }
  function Grid(el) { this.el = el; }
  Grid.prototype = { draw: function (t) { var b = document.createElement('table'), line = function (cells, tag) { var r = b.insertRow(); cells.forEach(function (c) { var x = document.createElement(tag); x.textContent = c === null || c === undefined ? '' : c; x.style.cssText = 'border:1px solid #d1d5db;padding:4px 10px;text-align:right'; r.append(x); }); }; b.style.cssText = 'border-collapse:collapse;font:14px system-ui,sans-serif;background:#fff;color:#111'; line(t.cols.map(function (c) { return c.label; }), 'th'); t.rows.forEach(function (r) { line(r, 'td'); }); this.el.replaceChildren(b); }, clearChart: function () { this.el.replaceChildren(); }, getSelection: function () { return []; } };
  var soon = function (f) { if (typeof f !== 'function') return; if (document.readyState === 'complete') setTimeout(f, 0); else window.addEventListener('load', function () { f(); }); };
  var kinds = { LineChart: 'line', ScatterChart: 'scatter', AreaChart: 'area', ColumnChart: 'column', BarChart: 'bar', PieChart: 'pie', ComboChart: 'column', CandlestickChart: 'rangeColumn', SteppedAreaChart: 'stepArea', Histogram: 'column' }, V = { DataTable: Table, Table: Grid, DataView: function (t) { var c = t.clone(); return c; }, arrayToDataTable: function (a, bare) { a = a.map(function (r) { return r.map(function (c) { return cell(c); }); }); return bare ? new Table(a[0].map(function (c, i) { return { label: '' }; }), a) : new Table(a[0].map(function (c) { return c && typeof c === 'object' ? c : { label: c }; }), a.slice(1)); }, events: { addListener: function (c, n, f) { heard.push([c, n, f]); return f; }, removeListener: function () {}, removeAllListeners: function () { heard = []; }, trigger: function () {} }, errors: { removeAll: function () {}, addError: function () {} }, NumberFormat: function () { this.format = function () {}; } };
  Object.keys(kinds).forEach(function (k) { V[k] = google(kinds[k]); });
  window.google = window.google || {}; window.google.visualization = V;
  window.google.charts = { load: function (v, o) { if (o && o.callback) soon(o.callback); return Promise.resolve(); }, setOnLoadCallback: soon, Line: google('line'), Bar: google('column'), Scatter: google('scatter') }; window.google.charts.Line.convertOptions = window.google.charts.Bar.convertOptions = window.google.charts.Scatter.convertOptions = function (o) { return o; };
  window.google.load = function (a, b, o) { if (o && o.callback) soon(o.callback); }; window.google.setOnLoadCallback = soon;
})();
