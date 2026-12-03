'use strict';
(function () {
  const D = DATA, M = D.meta, T = D.axis.t, FULL = D.axis.full;
  const DAY = 1440;
  const MON = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
  const COLORS = ['var(--s1)', 'var(--s2)', 'var(--s3)', 'var(--s4)', 'var(--s5)', 'var(--s6)', 'var(--s7)', 'var(--s8)'];
  const OTHER = 'var(--other)';
  const KINDS = [
    ['growth', 'Fastest growing tables', `Size growth per month, fitted over the last ${M.window} days, or since the last sudden change when that came later.`],
    ['accel', 'Growth speeding up', 'Growth in the last 30 days against the months before, where it has at least doubled.'],
    ['load', 'Load time rising', 'Load time per month, set against the size growth over the same snapshots.'],
    ['objsize', 'Objects getting bigger', `Average bytes per object at the start of the last ${M.window} days and now, where it grew by half or more.`],
    ['change', 'Sudden changes', 'Tables that grew or shrank by a quarter or more (and by at least 1 MB or 100 objects) from one snapshot to the next.'],
    ['structure', 'Sites and tables that came or went', 'Sites and tables that appeared after the first snapshot, or are missing from the latest one.'],
  ];

  // ------------------------------------------------------------------ state

  const state = { range: 0, ovMetric: 'z', ovMode: 'stack', metric: 'z', mode: 'stack' };
  try { Object.assign(state, JSON.parse(localStorage.getItem('leanconnectiontrendanalyser.view') || '{}')); } catch (e) { /* private window */ }
  function save() { try { localStorage.setItem('leanconnectiontrendanalyser.view', JSON.stringify(state)); } catch (e) { /* ignore */ } }

  // ------------------------------------------------------------------ formatting

  const pad = n => String(n).padStart(2, '0');
  const dt = t => new Date(t * 60000);
  const bad = v => v == null || Number.isNaN(v) || !Number.isFinite(v);
  function fDate(t) { const d = dt(t); return pad(d.getUTCDate()) + ' ' + MON[d.getUTCMonth()] + ' ' + d.getUTCFullYear(); }
  function fDateTime(t) { const d = dt(t); return fDate(t) + ' ' + pad(d.getUTCHours()) + ':' + pad(d.getUTCMinutes()); }
  function fixed(v, d) { return v.toFixed(d); }
  function sign(v, signed) { return v < 0 ? '−' : signed && v > 0 ? '+' : ''; }
  function fBytes(b, signed) {
    if (bad(b)) return '–';
    const s = sign(b, signed); b = Math.abs(b);
    const u = ['B', 'KB', 'MB', 'GB', 'TB']; let i = 0;
    while (b >= 1024 && i < u.length - 1) { b /= 1024; i++; }
    return s + (i === 0 ? Math.round(b) : b >= 100 ? fixed(b, 0) : b >= 10 ? fixed(b, 1) : fixed(b, 2)) + ' ' + u[i];
  }
  function fNum(n, signed) {
    if (bad(n)) return '–';
    const s = sign(n, signed); n = Math.abs(n);
    return s + (n >= 100 || Number.isInteger(n) ? Math.round(n).toLocaleString('en-US') : fixed(n, 1));
  }
  function fMs(ms, signed) {
    if (bad(ms)) return '–';
    const s = sign(ms, signed); ms = Math.abs(ms);
    if (ms < 10) return s + fixed(ms, 1) + ' ms';
    if (ms < 1000) return s + fixed(ms, 0) + ' ms';
    if (ms < 60000) return s + fixed(ms / 1000, ms < 10000 ? 2 : 1) + ' s';
    const sec = Math.round(ms / 1000);
    return s + Math.floor(sec / 60) + ' min ' + (sec % 60) + ' s';
  }
  function fPct(p) {
    if (bad(p)) return '–';
    const v = Math.abs(p * 100), t = v >= 10 ? fixed(v, 0) : fixed(v, 1);
    if (t === '0.0' || t === '0') return '0 %';
    return (p > 0 ? '+' : '−') + t + ' %';
  }
  function fShort(n) {
    const a = Math.abs(n);
    if (a >= 1e6) return fixed(n / 1e6, a >= 1e7 ? 0 : 1) + 'M';
    if (a >= 1e3) return fixed(n / 1e3, a >= 1e4 ? 0 : 1) + 'k';
    return String(Math.round(n * 100) / 100);
  }
  const esc = s => String(s).replace(/[&<>"]/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));
  const METRIC = {
    z: { label: 'Size', fmt: fBytes },
    o: { label: 'Objects', fmt: fNum },
    l: { label: 'Load time', fmt: fMs },
    pct: { label: 'Growth', fmt: fPct },
  };

  function el(tag, props, ...kids) {
    const e = document.createElement(tag);
    if (props) {
      for (const [k, v] of Object.entries(props)) {
        if (v == null || v === false) continue;
        if (k === 'class') e.className = v;
        else if (k === 'html') e.innerHTML = v;
        else if (k.startsWith('on')) e.addEventListener(k.slice(2), v);
        else e.setAttribute(k, v === true ? '' : v);
      }
    }
    for (const k of kids.flat()) if (k != null && k !== false) e.append(k instanceof Node ? k : String(k));
    return e;
  }

  // ------------------------------------------------------------------ data

  const KEY = (s, t) => s + '\u0001' + (t || '');
  const BY = new Map(D.series.map(x => [KEY(x.s, x.tb), x]));
  const SITES = D.series.filter(x => !x.tb);
  const TABLES = D.series.filter(x => x.tb);
  const BY_SITE = new Map();
  for (const x of TABLES) { if (!BY_SITE.has(x.s)) BY_SITE.set(x.s, []); BY_SITE.get(x.s).push(x); }
  const siteOf = x => BY.get(KEY(x.s));
  const isPresent = x => x.st.present && (!x.tb || siteOf(x).st.present);

  function undelta(a) { let p = null; return a.map(v => (v == null ? null : (p = p == null ? v : p + v))); }
  function values(x, m) {
    const k = '_' + m;
    if (!x[k]) x[k] = m === 'l' ? (x.l || T.map(() => null)) : undelta(x[m]);
    return x[k];
  }
  function lastVal(v) { for (let i = v.length - 1; i >= 0; i--) if (v[i] != null) return v[i]; return 0; }
  function sumValues(arrays, len) {
    const out = new Array(len).fill(null);
    for (const a of arrays) for (let i = 0; i < len; i++) if (a[i] != null) out[i] = (out[i] || 0) + a[i];
    return out;
  }
  const change = st => st.size - st.w[2];
  const changePct = st => (st.w[2] > 0 ? (st.size - st.w[2]) / st.w[2] : null);
  const tableNames = (() => {
    const m = new Map();
    for (const x of TABLES) {
      let a = m.get(x.tb);
      if (!a) m.set(x.tb, a = { id: x.tb, members: [], sites: 0, obj: 0, size: 0, w: 0, growth: null, load: null });
      a.members.push(x);
      if (!isPresent(x)) continue;
      a.sites++; a.obj += x.st.obj; a.size += x.st.size; a.w += x.st.w[2];
      if (x.st.tr) a.growth = (a.growth || 0) + x.st.tr.size;
      if (!bad(x.st.load)) a.load = (a.load || 0) + x.st.load;
    }
    return [...m.values()];
  })();

  // ------------------------------------------------------------------ small parts

  function section(title, note) {
    const s = el('section', null, el('h2', null, title));
    if (note) s.append(el('p', { class: 'note' }, note));
    return s;
  }
  function tile(label, value, sub, onclick) {
    return el(onclick ? 'button' : 'div', { class: 'tile', type: onclick ? 'button' : null, onclick },
      el('div', { class: 'l' }, label), el('div', { class: 'v' }, value), sub ? el('div', { class: 's' }, sub) : null);
  }
  function chips(label, opts, cur, onPick) {
    const box = el('div', { class: 'chips', role: 'group', 'aria-label': label });
    box.append(el('span', { class: 'lbl' }, label));
    for (const [text, v] of opts) {
      const b = el('button', { type: 'button', 'aria-pressed': String(v === cur) }, text);
      b.addEventListener('click', () => {
        for (const o of box.querySelectorAll('button')) o.setAttribute('aria-pressed', String(o === b));
        onPick(v);
      });
      box.append(b);
    }
    return box;
  }
  function link(text, fn) { return el('button', { type: 'button', onclick: fn }, text); }
  function needText() { return `needs ${M.trendMinPoints} snapshots over ${M.trendMinDays} days`; }

  function spark(v) {
    const pts = [];
    for (let i = 0; i < v.length; i++) if (v[i] != null) pts.push([T[i], v[i]]);
    if (pts.length < 2) return '';
    const w = 90, h = 20;
    let lo = Infinity, hi = -Infinity;
    for (const p of pts) { lo = Math.min(lo, p[1]); hi = Math.max(hi, p[1]); }
    const minSpan = Math.abs(hi) * 0.05;
    if (hi - lo < minSpan) lo = hi - minSpan;
    const x0 = pts[0][0], x1 = pts[pts.length - 1][0];
    const X = t => 1 + (t - x0) / Math.max(1, x1 - x0) * (w - 2);
    const Y = y => (hi === lo ? h / 2 : 1 + (1 - (y - lo) / (hi - lo)) * (h - 2));
    return `<svg class="spark" width="${w}" height="${h}" viewBox="0 0 ${w} ${h}" aria-hidden="true"><polyline points="${
      pts.map(p => X(p[0]).toFixed(1) + ',' + Y(p[1]).toFixed(1)).join(' ')}"/></svg>`;
  }

  // ------------------------------------------------------------------ sortable table

  function cmp(a, b, dir) {
    const na = a == null || Number.isNaN(a), nb = b == null || Number.isNaN(b);
    if (na || nb) return na === nb ? 0 : na ? 1 : -1; // empty values last, either way
    return (typeof a === 'string' ? a.localeCompare(b) : a - b) * dir;
  }

  function grid(o) {
    let sort = o.sort || [0, 1], q = '', all = false;
    const wrap = el('div', { class: 'gridwrap' });
    const count = el('span', { class: 'muted' });
    if (o.filter) {
      const inp = el('input', { type: 'search', placeholder: o.placeholder || 'Filter', 'aria-label': o.placeholder || 'Filter' });
      inp.addEventListener('input', () => { q = inp.value.trim().toLowerCase(); draw(); });
      wrap.append(el('div', { class: 'gridbar' }, inp, count));
    }
    const tbl = el('table', { class: 't' });
    wrap.append(el('div', { class: 'tw' }, tbl));
    const more = el('button', { type: 'button', class: 'more', onclick: () => { all = true; draw(); } });
    wrap.append(more);
    let shown = [];
    function draw() {
      let rows = q ? o.rows.filter(r => o.filter(r).toLowerCase().includes(q)) : o.rows.slice();
      const c = o.cols[sort[0]];
      if (c.v) rows.sort((a, b) => cmp(c.v(a), c.v(b), sort[1]));
      const lim = all ? rows.length : o.limit || 50;
      shown = rows.slice(0, lim);
      const head = o.cols.map((c, i) => `<th${c.num ? ' class="num"' : ''}${c.tip ? ` title="${esc(c.tip)}"` : ''}${
        c.v ? ` data-i="${i}" tabindex="0" aria-sort="${sort[0] === i ? (sort[1] > 0 ? 'ascending' : 'descending') : 'none'}"` : ''}>${
        esc(c.l)}${sort[0] === i ? (sort[1] > 0 ? ' ↑' : ' ↓') : ''}</th>`).join('');
      const body = shown.map((r, k) => `<tr data-k="${k}"${o.onRow ? ' class="click"' : ''}>${
        o.cols.map(c => `<td class="${c.num ? 'num' : c.name ? 'name' : ''}">${c.f(r)}</td>`).join('')}</tr>`).join('');
      tbl.innerHTML = `<thead><tr>${head}</tr></thead><tbody>${body}</tbody>`;
      count.textContent = q ? `${rows.length} of ${o.rows.length}` : `${o.rows.length}`;
      more.hidden = rows.length <= lim;
      more.textContent = `Show all ${rows.length}`;
    }
    function sortBy(i) {
      sort = sort[0] === i ? [i, -sort[1]] : [i, o.cols[i].text ? 1 : -1];
      draw();
    }
    tbl.addEventListener('click', e => {
      const th = e.target.closest('th[data-i]');
      if (th) { sortBy(+th.dataset.i); return; }
      const tr = e.target.closest('tbody tr');
      if (tr && o.onRow) o.onRow(shown[+tr.dataset.k]);
    });
    tbl.addEventListener('keydown', e => {
      const th = e.target.closest('th[data-i]');
      if (th && (e.key === 'Enter' || e.key === ' ')) { e.preventDefault(); sortBy(+th.dataset.i); }
    });
    if (!o.rows.length) { wrap.innerHTML = ''; wrap.append(el('p', { class: 'muted' }, o.empty || 'Nothing to show.')); return wrap; }
    draw();
    return wrap;
  }

  /** The usual columns for a site or a table; r = {id, x, st}. */
  function cols(first, extra) {
    const c = [
      { l: first, v: r => r.id, text: true, name: true, f: r => esc(r.id) + (isPresent(r.x) ? '' : ' <span class="tag">gone</span>') },
      ...(extra || []),
      { l: 'Objects', num: true, v: r => r.st.obj, f: r => fNum(r.st.obj) },
      { l: 'Size', num: true, v: r => r.st.size, f: r => fBytes(r.st.size) },
      { l: 'Change', num: true, tip: `Since the first snapshot of the last ${M.window} days`, v: r => change(r.st),
        f: r => (change(r.st) ? fBytes(change(r.st), true) + `<span class="sub">${fPct(changePct(r.st))}</span>` : '<span class="muted">0</span>') },
      { l: 'Growth/month', num: true, tip: 'Fitted size growth per month', v: r => r.st.tr && r.st.tr.size,
        f: r => (r.st.tr ? fBytes(r.st.tr.size, true) : '<span class="muted">–</span>') },
      { l: '%/month', num: true, v: r => r.st.tr && r.st.tr.pct, f: r => (r.st.tr ? fPct(r.st.tr.pct) : '<span class="muted">–</span>') },
      { l: 'In 12 months', num: true, tip: 'Size in a year at the fitted rate', v: r => r.st.tr && r.st.tr.proj,
        f: r => (r.st.tr ? fBytes(r.st.tr.proj) : '<span class="muted">–</span>') },
      { l: 'Avg object', num: true, v: r => (r.st.obj ? r.st.size / r.st.obj : null), f: r => (r.st.obj ? fBytes(r.st.size / r.st.obj) : '<span class="muted">–</span>') },
      { l: 'Load', num: true, tip: 'Load time, median of the last measurements', v: r => r.st.load, f: r => fMs(r.st.load) },
      { l: 'Load/month', num: true, tip: 'Fitted load time change per month', v: r => r.st.ld && r.st.ld[1],
        f: r => (r.st.ld ? fPct(r.st.ld[1]) : '<span class="muted">–</span>') },
      { l: 'Size over time', f: r => spark(values(r.x, 'z')) },
    ];
    return c;
  }
  function defaultSort(rows, columns) {
    const i = columns.findIndex(c => c.l === 'Growth/month');
    if (rows.some(r => r.st.tr)) return [i, -1];
    return [columns.findIndex(c => c.l === 'Size'), -1];
  }

  // ------------------------------------------------------------------ charts

  const mounted = new Set();
  function mountChart(host, build) {
    host._build = build;
    mounted.add(host);
    requestAnimationFrame(() => drawChart(host));
    return host;
  }
  function redrawCharts() {
    for (const h of mounted) { if (!h.isConnected) mounted.delete(h); else drawChart(h); }
  }
  let resizeTimer;
  addEventListener('resize', () => { clearTimeout(resizeTimer); resizeTimer = setTimeout(redrawCharts, 120); });

  function niceTicks(min, max, n) {
    if (!(max > min)) max = min + 1;
    const raw = (max - min) / Math.max(1, n);
    const mag = Math.pow(10, Math.floor(Math.log10(raw)));
    const f = raw / mag;
    const step = (f > 5 ? 10 : f > 2 ? 5 : f > 1 ? 2 : 1) * mag;
    const out = [];
    for (let v = Math.floor(min / step) * step; v < max + step * 0.999 && out.length < 40; v += step) out.push(Math.round(v / step) * step);
    return { ticks: out, step };
  }

  function yScale(min, max, unit, n) {
    let scale = 1, suffix = '';
    const top = Math.max(Math.abs(min), Math.abs(max));
    if (unit === 'z') {
      const u = ['B', 'KB', 'MB', 'GB', 'TB']; let k = 0;
      while (k < 4 && top / Math.pow(1024, k) >= 1024) k++;
      scale = Math.pow(1024, k); suffix = ' ' + u[k];
    } else if (unit === 'l') {
      if (top >= 2000) { scale = 1000; suffix = ' s'; } else suffix = ' ms';
    } else if (unit === 'pct') { scale = 0.01; suffix = ' %'; }
    const { ticks, step } = niceTicks(min / scale, max / scale, n);
    const dec = step >= 1 ? 0 : Math.min(4, Math.ceil(-Math.log10(step)));
    const label = v => (unit === 'o' ? fShort(v) : (unit === 'pct' && v > 0 ? '+' : '') + (v < 0 ? '−' : '') + Math.abs(v).toFixed(dec) + suffix);
    return ticks.map(v => ({ v: v * scale, label: label(v) }));
  }

  function dateTicks(x0, x1, maxN) {
    const span = x1 - x0;
    for (const s of [1, 2, 7, 14]) if (span / (s * DAY) <= maxN) return dayTicks(x0, x1, s);
    for (const s of [1, 2, 3, 6, 12, 24]) if (span / (s * 30.44 * DAY) <= maxN) return monthTicks(x0, x1, s);
    return monthTicks(x0, x1, 60);
  }
  function dayTicks(x0, x1, s) {
    let t = Math.ceil(x0 / DAY) * DAY;
    if (s >= 7) t += ((8 - dt(t).getUTCDay()) % 7) * DAY; // weeks start on Monday
    const out = [];
    for (; t <= x1; t += s * DAY) { const d = dt(t); out.push({ t, label: d.getUTCDate() + ' ' + MON[d.getUTCMonth()] }); }
    return out;
  }
  function monthTicks(x0, x1, s) {
    const d = dt(x0);
    let y = d.getUTCFullYear(), m = d.getUTCMonth() + 1;
    if (m > 11) { m = 0; y++; }
    while (m % Math.min(s, 12) !== 0) { m++; if (m > 11) { m = 0; y++; } }
    const out = [];
    for (;;) {
      const t = Date.UTC(y, m, 1) / 60000;
      if (t > x1) break;
      out.push({ t, label: m === 0 || !out.length ? MON[m] + ' ' + y : MON[m] });
      m += s;
      while (m > 11) { m -= 12; y++; }
    }
    return out;
  }

  /**
   * cfg: { t: times, series: [{name, v, color, dash, open}], unit: 'z'|'o'|'l'|'pct', stacked, height, full }
   * Empty values are skipped (lines go on to the next value); a stacked chart counts them as 0.
   */
  function drawChart(host) {
    const cfg = host._build();
    host.innerHTML = '';
    const W = Math.max(280, host.clientWidth || 800), H = cfg.height || 240;
    const m = { l: 62, r: 14, t: 10, b: 24 };
    const tt = cfg.t, from = state.range ? M.last - state.range * DAY : -Infinity;
    const series = cfg.series.filter(s => s.v.some(v => v != null));
    const idx = [];
    // a partial snapshot lacks most sites: stacked over sites it would dip, so it is left out there
    const skip = i => cfg.acrossSites && cfg.stacked && cfg.full && !cfg.full[i];
    for (let i = 0; i < tt.length; i++) if (tt[i] >= from && !skip(i) && series.some(s => s.v[i] != null)) idx.push(i);
    if (!idx.length) { host.append(el('div', { class: 'empty' }, state.range ? 'No snapshots in this period.' : 'No values.')); return; }
    const stacked = !!cfg.stacked;
    const tops = series.map(() => []);
    let lo = Infinity, hi = -Infinity;
    for (const i of idx) {
      let acc = 0;
      series.forEach((s, k) => {
        const v = s.v[i];
        if (stacked) { acc += v || 0; tops[k][i] = acc; lo = Math.min(lo, acc); hi = Math.max(hi, acc); }
        else if (v != null) { lo = Math.min(lo, v); hi = Math.max(hi, v); }
      });
    }
    if (cfg.unit !== 'pct' || lo > 0) lo = Math.min(0, lo);
    if (cfg.unit === 'pct') { lo = Math.min(lo, 0); hi = Math.max(hi, 0); }
    if (hi === lo) hi = lo + (Math.abs(lo) || 1);
    const ticks = yScale(lo, hi, cfg.unit, Math.max(3, Math.round((H - m.t - m.b) / 48)));
    lo = Math.min(lo, ticks[0].v); hi = Math.max(hi, ticks[ticks.length - 1].v);
    let x0 = tt[idx[0]], x1 = tt[idx[idx.length - 1]];
    if (x1 === x0) { x0 -= DAY; x1 += DAY; }
    const X = t => m.l + (t - x0) / (x1 - x0) * (W - m.l - m.r);
    const Y = v => m.t + (1 - (v - lo) / (hi - lo)) * (H - m.t - m.b);
    const P = (t, v) => X(t).toFixed(1) + ',' + Y(v).toFixed(1);
    let svg = `<svg width="${W}" height="${H}" viewBox="0 0 ${W} ${H}" role="img" aria-label="${esc(cfg.label || 'chart')}">`;
    for (const k of ticks) {
      const y = Y(k.v).toFixed(1);
      svg += `<line class="${k.v === 0 ? 'zero' : 'grid'}" x1="${m.l}" x2="${W - m.r}" y1="${y}" y2="${y}"/><text class="ylab" x="${m.l - 6}" y="${(+y + 4).toFixed(1)}">${esc(k.label)}</text>`;
    }
    for (const k of dateTicks(x0, x1, Math.max(2, Math.floor((W - m.l - m.r) / 80)))) {
      const x = X(k.t).toFixed(1);
      svg += `<line class="tick" x1="${x}" x2="${x}" y1="${H - m.b}" y2="${H - m.b + 4}"/><text class="xlab" x="${x}" y="${H - 6}">${esc(k.label)}</text>`;
    }
    const dots = idx.length <= 40;
    if (stacked) {
      series.forEach((s, k) => {
        const up = idx.map(i => P(tt[i], tops[k][i]));
        const down = idx.map(i => P(tt[i], k ? tops[k - 1][i] : Math.max(lo, 0))).reverse();
        if (idx.length === 1) {
          const x = X(tt[idx[0]]);
          const y1 = Y(tops[k][idx[0]]), y0 = Y(k ? tops[k - 1][idx[0]] : Math.max(lo, 0));
          svg += `<rect x="${(x - 10).toFixed(1)}" width="20" y="${y1.toFixed(1)}" height="${Math.max(0, y0 - y1).toFixed(1)}" style="fill:${s.color}" opacity=".85"/>`;
          return;
        }
        svg += `<path class="area" d="M${up.join('L')}L${down.join('L')}Z" style="fill:${s.color}"/><path class="aline" d="M${up.join('L')}"/>`;
      });
    } else {
      for (const s of series) {
        let d = '';
        for (const i of idx) if (s.v[i] != null) d += (d ? 'L' : 'M') + P(tt[i], s.v[i]);
        svg += `<path class="line" d="${d}" style="stroke:${s.color}${s.dash ? ';stroke-dasharray:5 4;stroke-width:1.4' : ''}"/>`;
        if (dots && !s.dash) for (const i of idx) if (s.v[i] != null) svg += `<circle cx="${X(tt[i]).toFixed(1)}" cy="${Y(s.v[i]).toFixed(1)}" r="2.6" style="fill:${s.color}"/>`;
      }
    }
    svg += `<line class="hover" x1="0" x2="0" y1="${m.t}" y2="${H - m.b}" visibility="hidden"/>`;
    svg += `<rect class="overlay" x="${m.l}" y="${m.t}" width="${W - m.l - m.r}" height="${H - m.t - m.b}"/></svg>`;
    host.innerHTML = svg;
    const tip = el('div', { class: 'tip' });
    host.append(tip);
    const svgEl = host.querySelector('svg'), hover = svgEl.querySelector('.hover'), overlay = svgEl.querySelector('.overlay');
    const fmt = METRIC[cfg.unit].fmt;
    function show(e) {
      const r = svgEl.getBoundingClientRect(), x = e.clientX - r.left;
      let best = idx[0], bd = Infinity;
      for (const i of idx) { const d = Math.abs(X(tt[i]) - x); if (d < bd) { bd = d; best = i; } }
      const hx = X(tt[best]).toFixed(1);
      hover.setAttribute('x1', hx); hover.setAttribute('x2', hx); hover.setAttribute('visibility', 'visible');
      const rows = series.filter(s => s.v[best] != null).map(s => [s, s.v[best]]);
      if (!stacked) rows.sort((a, b) => b[1] - a[1]);
      else rows.reverse();
      let html = `<div class="d">${fDateTime(tt[best])}${cfg.full && !cfg.full[best] ? ' · partial snapshot' : ''}</div><table>`;
      for (const [s, v] of rows.slice(0, 12)) html += `<tr><td><span class="sw" style="background:${s.color}"></span>${esc(s.name)}</td><td>${fmt(v)}</td></tr>`;
      if (rows.length > 12) html += `<tr><td class="muted">${rows.length - 12} more</td><td></td></tr>`;
      if (stacked && rows.length > 1) html += `<tr class="tot"><td>Total</td><td>${fmt(rows.reduce((a, r) => a + r[1], 0))}</td></tr>`;
      tip.innerHTML = html + '</table>';
      tip.style.display = 'block';
      const left = +hx + 14, w = tip.offsetWidth;
      tip.style.left = (left + w > W ? Math.max(0, +hx - w - 14) : left) + 'px';
      tip.style.top = m.t + 'px';
    }
    overlay.addEventListener('mousemove', show);
    overlay.addEventListener('mouseleave', () => { tip.style.display = 'none'; hover.setAttribute('visibility', 'hidden'); });
    if (series.length > 1 || cfg.legend) {
      const lg = el('div', { class: 'legend' });
      for (const s of (stacked ? series.slice().reverse() : series)) {
        const sw = el('span', { class: 'sw', style: `background:${s.color}` });
        lg.append(s.open ? el('button', { type: 'button', onclick: s.open, title: 'Open' }, sw, s.name) : el('span', null, sw, s.name));
      }
      host.append(lg);
    }
  }

  /** Index mode: each line as the change since its first value in the period. */
  function indexed(v, tt) {
    const from = state.range ? M.last - state.range * DAY : -Infinity;
    let base = null;
    return v.map((x, i) => {
      if (x == null || tt[i] < from) return null;
      if (base == null) base = x;
      return base > 0 ? x / base - 1 : null;
    });
  }

  /** Top n series by their latest value, the rest summed. */
  function topSeries(items, labelOf, m, n, otherLabel, open) {
    const list = items.map(x => ({ x, v: values(x, m) })).filter(e => e.v.some(v => v != null))
      .map(e => ({ ...e, last: lastVal(e.v) })).sort((a, b) => b.last - a.last);
    const out = list.slice(0, n).map((e, i) => ({ name: labelOf(e.x), v: e.v, color: COLORS[i % COLORS.length], open: open ? () => open(e.x) : null }));
    const rest = list.slice(n);
    if (rest.length) out.push({ name: `${rest.length} ${otherLabel}`, v: sumValues(rest.map(e => e.v), T.length), color: OTHER });
    return out;
  }

  // ------------------------------------------------------------------ page

  const app = document.getElementById('app');
  app.innerHTML = '';
  app.append(header(), tiles(), highlights(), overview(), sitesSection(), tablesSection(), changesSection(), snapshotsSection());

  function header() {
    const span = fDate(M.first) + (fDate(M.last) !== fDate(M.first) ? ' – ' + fDate(M.last) : '');
    return el('header', { class: 'top' },
      el('div', null,
        el('h1', null, 'LeanConnection table trends'),
        el('p', { class: 'meta' }, `${span} · ${M.count} snapshots${M.partial ? ` (${M.partial} partial)` : ''} · ${M.files.join(', ')} · made ${M.generated}`)),
      chips('Period', [['All', 0], ['1 year', 365], ['90 days', 90], ['30 days', 30]], state.range, v => { state.range = v; save(); redrawCharts(); }));
  }

  function tiles() {
    const t = D.total, tr = t.tr;
    const sites = SITES.filter(isPresent), tables = TABLES.filter(isPresent);
    const fastest = sites.filter(x => x.st.tr).sort((a, b) => b.st.tr.size - a.st.tr.size)[0];
    return el('div', { class: 'tiles' },
      tile('Total size', fBytes(t.size), tr ? `${fBytes(tr.size, true)}/month (${fPct(tr.pct)})` : `${fBytes(t.size - t.w[2], true)} since ${fDate(t.w[0])}`),
      tile('Objects', fNum(t.obj), tr ? `${fNum(tr.obj, true)}/month` : `${fNum(t.obj - t.w[1], true)} since ${fDate(t.w[0])}`),
      tile('Sites', fNum(sites.length), `${fNum(tables.length)} tables`),
      tile('In 12 months', tr ? fBytes(tr.proj) : '–', tr ? 'all sites, at the current rate' : needText()),
      tile('Loading every table', fMs(t.load), t.ld ? `${fMs(t.ld[0], true)}/month (${fPct(t.ld[1])})` : 'sum of the load times'),
      fastest ? tile('Fastest growing site', fastest.s, `${fBytes(fastest.st.tr.size, true)}/month`, () => openSite(fastest.s)) : null);
  }

  function highlights() {
    const sec = section('Highlights', 'What changed most. Click a line to see its chart. ▲ marks the ones worth a closer look.');
    const anyTrend = D.total.tr || TABLES.some(x => x.st.tr);
    if (!anyTrend) {
      const days = Math.round((M.last - M.first) / DAY);
      sec.append(el('p', { class: 'note' }, `No growth rates yet: they need ${M.trendMinPoints} snapshots spread over ${M.trendMinDays} days, and these files cover ${days} days. Until then the report shows the change between snapshots.`));
    }
    const groups = KINDS.map(([k, title, note]) => ({ k, title, note, fs: D.findings.filter(f => f.k === k) })).filter(g => g.fs.length);
    if (!groups.length) { sec.append(el('p', { class: 'card muted' }, 'Nothing stands out: no table grows fast, jumps, or loads slower.')); return sec; }
    const box = el('div', { class: 'fgroups' });
    for (const g of groups) {
      const warns = g.fs.filter(f => f.warn).length;
      const det = el('details', { class: 'fg', open: true },
        el('summary', null, el('span', { class: 'gt' }, g.title),
          el('span', { class: 'gc' }, String(g.fs.length), warns ? el('span', { class: 'warnc' }, ` · ▲ ${warns}`) : null)),
        el('p', { class: 'note' }, g.note));
      const list = el('div', { class: 'flist' });
      const show = n => {
        list.innerHTML = '';
        for (const f of g.fs.slice(0, n)) list.append(findingRow(f));
        if (g.fs.length > n) list.append(el('button', { type: 'button', class: 'more', onclick: () => show(g.fs.length) }, `Show all ${g.fs.length}`));
      };
      show(6);
      det.append(list);
      box.append(det);
    }
    sec.append(box);
    return sec;
  }

  function findingRow(f) {
    return el('button', { type: 'button', class: 'fr' + (f.warn ? ' w' : ''), onclick: () => (f.table ? openSeries(f.site, f.table) : openSite(f.site)) },
      el('span', { class: 'ic', title: f.warn ? 'Worth a closer look' : '' }, f.warn ? '▲' : '●'),
      el('span', { class: 'who' }, f.site, f.table ? el('span', { class: 'tb' }, ' · ' + f.table) : null),
      el('span', { class: 'txt' }, f.text));
  }

  function overview() {
    const ov = D.overview;
    const sec = section('Growth over time', `Full snapshots only. The ${ov.rows.length - 2} largest sites, and the others together. "Growth %" shows each as the change since the start of the period. Click a name in the legend to open the site.`);
    const host = el('div', { class: 'chart' });
    sec.append(el('div', { class: 'bar' },
      chips('Show', [['Size', 'z'], ['Objects', 'o'], ['Load time', 'l']], state.ovMetric, v => { state.ovMetric = v; save(); drawChart(host); }),
      chips('As', [['Stacked', 'stack'], ['Lines', 'lines'], ['Growth %', 'index']], state.ovMode, v => { state.ovMode = v; save(); drawChart(host); })),
    el('div', { class: 'card' }, host));
    mountChart(host, () => {
      const m = state.ovMetric;
      let series = ov.rows.filter(r => r.id !== '*').map((r, i) => ({
        name: r.id === '' ? 'Other sites' : r.id,
        v: r[m],
        color: r.id === '' ? OTHER : COLORS[i % COLORS.length],
        open: r.id ? () => openSite(r.id) : null,
      }));
      if (state.ovMode === 'index') series = series.map(s => ({ ...s, v: indexed(s.v, ov.t) }));
      return { t: ov.t, series, unit: state.ovMode === 'index' ? 'pct' : m, stacked: state.ovMode === 'stack', height: 300, legend: true, label: 'Growth over time' };
    });
    return sec;
  }

  function sitesSection() {
    const sec = section('Sites', `Change is since the first snapshot of the last ${M.window} days; growth per month is fitted over the same days, or since the last sudden change. Click a site for its tables.`);
    const rows = SITES.map(x => ({ x, id: x.s, st: x.st, tables: (BY_SITE.get(x.s) || []).filter(isPresent).length }));
    const c = cols('Site', [{ l: 'Tables', num: true, v: r => r.tables, f: r => fNum(r.tables) }]);
    sec.append(grid({ rows, cols: c, sort: defaultSort(rows, c), onRow: r => openSite(r.id), filter: r => r.id, placeholder: 'Filter sites', limit: 100 }));
    return sec;
  }

  function tablesSection() {
    const sec = section('Tables in all sites', 'Each table summed over the sites that have it. Click one to compare the sites.');
    const rows = tableNames.map(a => ({
      id: a.id, a,
      st: { obj: a.obj, size: a.size, w: [0, 0, a.w], tr: a.growth == null ? null : { size: a.growth, pct: a.size ? a.growth / a.size : null }, load: a.load },
    }));
    const c = [
      { l: 'Table', v: r => r.id, text: true, name: true, f: r => esc(r.id) },
      { l: 'Sites', num: true, v: r => r.a.sites, f: r => fNum(r.a.sites) },
      { l: 'Objects', num: true, v: r => r.st.obj, f: r => fNum(r.st.obj) },
      { l: 'Size', num: true, v: r => r.st.size, f: r => fBytes(r.st.size) },
      { l: 'Change', num: true, tip: `Since the first snapshot of the last ${M.window} days`, v: r => change(r.st),
        f: r => (change(r.st) ? fBytes(change(r.st), true) + `<span class="sub">${fPct(changePct(r.st))}</span>` : '<span class="muted">0</span>') },
      { l: 'Growth/month', num: true, v: r => r.st.tr && r.st.tr.size, f: r => (r.st.tr ? fBytes(r.st.tr.size, true) : '<span class="muted">–</span>') },
      { l: '%/month', num: true, v: r => r.st.tr && r.st.tr.pct, f: r => (r.st.tr ? fPct(r.st.tr.pct) : '<span class="muted">–</span>') },
      { l: 'Load', num: true, tip: 'Sum of the load times', v: r => r.st.load, f: r => fMs(r.st.load) },
      { l: 'Size over time', f: r => spark(nameSum(r.a, 'z')) },
    ];
    sec.append(grid({ rows, cols: c, sort: defaultSort(rows, c), onRow: r => openName(r.id), filter: r => r.id, placeholder: 'Filter tables', limit: 30 }));
    return sec;
  }
  /** A table summed over its sites, at full snapshots only (a partial one would dip). */
  function nameSum(a, m) {
    if (a['_sum' + m]) return a['_sum' + m];
    const s = sumValues(a.members.map(x => values(x, m)), T.length).map((v, i) => (FULL[i] ? v : null));
    return (a['_sum' + m] = s);
  }

  function changesSection() {
    const sec = section('Sudden changes', 'Every jump of a quarter or more (and at least 1 MB or 100 objects) from one snapshot to the next, latest first. ▲ marks half or more of a sizeable table gone at once.');
    const rows = [];
    for (const c of D.changes) for (const it of c.items) rows.push({ site: c.site, from: c.from, to: c.to, table: it[0], o0: it[1], o1: it[2], z0: it[3], z1: it[4], drop: it[5] });
    const delta = (a, b, f) => (a === b ? '<span class="muted">same</span>' : `${f(a)} → ${f(b)}<span class="sub">${a > 0 ? fPct((b - a) / a) : 'new'}</span>`);
    sec.append(grid({
      rows,
      cols: [
        { l: 'When', v: r => r.to, f: r => `<span title="${fDateTime(r.from)} → ${fDateTime(r.to)}">${fDate(r.from)} → ${fDate(r.to)}</span>` },
        { l: 'Site', v: r => r.site, text: true, name: true, f: r => esc(r.site) },
        { l: 'Table', v: r => r.table, text: true, name: true, f: r => esc(r.table) + (r.drop ? ' <span class="tag w">▲ dropped</span>' : '') },
        { l: 'Objects', num: true, v: r => r.o1 - r.o0, f: r => delta(r.o0, r.o1, fNum) },
        { l: 'Size', num: true, v: r => r.z1 - r.z0, f: r => delta(r.z0, r.z1, fBytes) },
      ],
      sort: [0, -1], onRow: r => openSeries(r.site, r.table), filter: r => r.site + ' ' + r.table, placeholder: 'Filter', limit: 25,
      empty: 'No sudden changes.',
    }));
    return sec;
  }

  function snapshotsSection() {
    const sec = el('section');
    const det = el('details', { class: 'fold' }, el('summary', null, `Snapshots (${M.count})${M.partial ? ` · ${M.partial} partial` : ''}${M.warnings.length ? ` · ${M.warnings.length + M.moreWarnings} notes` : ''}`));
    det.append(el('p', { class: 'note' }, 'A partial snapshot has far fewer sites than the ones around it. Its sites still count for their own charts, but it is left out of the totals, which would dip.'));
    det.append(grid({
      rows: D.snapshots,
      cols: [
        { l: 'Date', v: r => r.t, f: r => fDateTime(r.t) },
        { l: 'Sites', num: true, v: r => r.sites, f: r => fNum(r.sites) },
        { l: 'Tables', num: true, v: r => r.tables, f: r => fNum(r.tables) },
        { l: 'File', v: r => r.file, text: true, f: r => esc(r.file) },
        { l: 'Partial', v: r => r.partial || '', text: true, name: true, f: r => (r.partial ? esc(r.partial) : '') },
      ],
      sort: [0, -1], limit: 20,
    }));
    if (M.warnings.length) {
      det.append(el('h3', null, 'Notes from reading the files'),
        el('ul', { class: 'warnings' }, M.warnings.map(w => el('li', null, w)), M.moreWarnings ? el('li', null, `and ${M.moreWarnings} more`) : null));
    }
    if (M.bucketDays) det.append(el('p', { class: 'note' }, `Charts show one point per ${M.bucketDays} day${M.bucketDays > 1 ? 's' : ''} (the last snapshot in it); the analysis uses every snapshot.`));
    sec.append(det);
    return sec;
  }

  // ------------------------------------------------------------------ detail dialog

  const dlg = document.getElementById('dlg');
  const stack = [];
  dlg.addEventListener('click', e => { if (e.target === dlg) dlg.close(); });
  dlg.addEventListener('close', () => { stack.length = 0; });
  function openView(v) { stack.push(v); showView(); }
  const openSite = site => openView({ kind: 'site', site });
  const openSeries = (site, table) => openView({ kind: 'series', site, table });
  const openName = name => openView({ kind: 'name', name });

  function showView() {
    const v = stack[stack.length - 1];
    dlg.innerHTML = '';
    const body = el('div', { class: 'db' });
    const title = v.kind === 'site' ? siteView(v.site, body) : v.kind === 'series' ? seriesView(v.site, v.table, body) : nameView(v.name, body);
    const head = el('div', { class: 'dh' });
    if (stack.length > 1) head.append(el('button', { type: 'button', onclick: () => { stack.pop(); showView(); } }, '‹ Back'));
    head.append(el('h2', { id: 'dlg-title' }, title), el('button', { type: 'button', 'aria-label': 'Close', onclick: () => dlg.close() }, '✕'));
    dlg.append(head, body);
    if (!dlg.open) dlg.showModal();
    dlg.scrollTop = 0;
  }

  function statTiles(x) {
    const st = x.st, tr = st.tr;
    let growthSub = needText();
    if (tr) growthSub = `${fPct(tr.pct)}/month since ${fDate(tr.from)}`;
    else if (st.steps && st.n >= M.trendMinPoints) growthSub = `since the last sudden change: ${needText()}`;
    return el('div', { class: 'tiles small' },
      tile('Size', fBytes(st.size), change(st) ? `${fBytes(change(st), true)} since ${fDate(st.w[0])}` : `no change since ${fDate(st.w[0])}`),
      tile('Objects', fNum(st.obj), st.obj ? `${fBytes(st.size / st.obj)} each` + (st.ao ? `, was ${fBytes(st.ao[1])}` : '') : ''),
      tile('Growth', tr ? fBytes(tr.size, true) + '/month' : '–', growthSub),
      tile('In 12 months', tr ? fBytes(tr.proj) : '–', tr ? 'at this rate' : ''),
      tile('Load time', fMs(st.load), st.ld ? `${fMs(st.ld[0], true)}/month (${fPct(st.ld[1])})` : !bad(st.mpm) ? `${fMs(st.mpm)} per MB` : ''),
      tile('Seen', fDate(st.lt), `${fNum(st.n)} snapshots since ${fDate(st.ft)}`));
  }

  function metricBar(hostFn, withLoad, withMode) {
    const opts = [['Size', 'z'], ['Objects', 'o']];
    if (withLoad) opts.push(['Load time', 'l']);
    if (!withLoad && state.metric === 'l') state.metric = 'z';
    const bar = el('div', { class: 'bar' }, chips('Show', opts, state.metric, v => { state.metric = v; save(); drawChart(hostFn()); }));
    if (withMode) bar.append(chips('As', [['Stacked', 'stack'], ['Lines', 'lines']], state.mode, v => { state.mode = v; save(); drawChart(hostFn()); }));
    return bar;
  }

  function siteView(id, body) {
    const x = BY.get(KEY(id));
    if (!x) { body.append('Not found.'); return id; }
    const tbs = BY_SITE.get(id) || [];
    const host = el('div', { class: 'chart' });
    body.append(statTiles(x), metricBar(() => host, tbs.some(t => t.l), true), el('div', { class: 'card' }, host));
    mountChart(host, () => {
      const m = state.metric;
      const items = tbs.filter(t => m !== 'l' || t.l);
      return { t: T, series: topSeries(items, t => t.tb, m, 8, 'other tables', t => openSeries(id, t.tb)), unit: m, stacked: state.mode === 'stack', height: 280, legend: true, full: FULL };
    });
    body.append(el('h3', null, `Tables (${tbs.length})`));
    const rows = tbs.map(t => ({ x: t, id: t.tb, st: t.st }));
    const c = cols('Table');
    body.append(grid({ rows, cols: c, sort: defaultSort(rows, c), onRow: r => openSeries(id, r.id), filter: r => r.id, placeholder: 'Filter tables', limit: 200 }));
    return id + (x.st.present ? '' : ' (gone)');
  }

  function fitLine(x, m) {
    const st = x.st;
    if ((m === 'z' || m === 'o') && st.tr) {
      const perMin = (m === 'z' ? st.tr.size : st.tr.obj) / (30.44 * DAY), last = m === 'z' ? st.size : st.obj;
      return { name: 'Trend', dash: true, color: 'var(--s2)', v: T.map(t => (t >= st.tr.from && t <= st.lt ? last + perMin * (t - st.lt) : null)) };
    }
    if (m === 'l' && st.ld && st.tr) {
      const perMin = st.ld[0] / (30.44 * DAY), mid = (st.tr.from + st.lt) / 2;
      return { name: 'Trend', dash: true, color: 'var(--s2)', v: T.map(t => (t >= st.tr.from && t <= st.lt ? st.ld[2] + perMin * (t - mid) : null)) };
    }
    return null;
  }

  function seriesView(site, table, body) {
    const x = BY.get(KEY(site, table));
    if (!x) { body.append('Not found.'); return site + ' · ' + table; }
    body.append(el('p', { class: 'links' }, link('‹ ' + site, () => openSite(site)), ' · ', link(`${table} in all sites`, () => openName(table))));
    body.append(statTiles(x));
    for (const m of x.l ? ['z', 'o', 'l'] : ['z', 'o']) {
      const host = el('div', { class: 'chart small' });
      body.append(el('h3', null, METRIC[m].label), el('div', { class: 'card' }, host));
      mountChart(host, () => {
        const series = [{ name: METRIC[m].label, v: values(x, m), color: 'var(--s1)' }];
        const fit = fitLine(x, m);
        if (fit) series.push(fit);
        return { t: T, series, unit: m, height: 170, full: FULL, label: METRIC[m].label };
      });
    }
    const steps = [];
    for (const c of D.changes) if (c.site === site) for (const it of c.items) if (it[0] === table) steps.push({ c, it });
    if (steps.length) {
      body.append(el('h3', null, 'Sudden changes'));
      const ul = el('ul', { class: 'warnings' });
      for (const { c, it } of steps) {
        ul.append(el('li', null, `${fDate(c.from)} → ${fDate(c.to)}: ${fNum(it[1])} → ${fNum(it[2])} objects, ${fBytes(it[3])} → ${fBytes(it[4])}${it[5] ? ' ▲' : ''}`));
      }
      body.append(ul);
    }
    return site + ' · ' + table;
  }

  function nameView(name, body) {
    const members = TABLES.filter(t => t.tb === name);
    const a = tableNames.find(n => n.id === name);
    const host = el('div', { class: 'chart' });
    body.append(el('div', { class: 'tiles small' },
      tile('Sites', fNum(a.sites), `of ${fNum(SITES.filter(isPresent).length)}`),
      tile('Size', fBytes(a.size), `${fNum(a.obj)} objects`),
      tile('Growth', a.growth == null ? '–' : fBytes(a.growth, true) + '/month', a.growth == null ? needText() : 'sum of the sites'),
      tile('Load time', fMs(a.load), 'sum of the sites')));
    body.append(metricBar(() => host, members.some(t => t.l), true), el('div', { class: 'card' }, host));
    mountChart(host, () => {
      const m = state.metric;
      const items = members.filter(t => m !== 'l' || t.l);
      return { t: T, series: topSeries(items, t => t.s, m, 8, 'other sites', t => openSeries(t.s, name)), unit: m, stacked: state.mode === 'stack', height: 280, legend: true, full: FULL, acrossSites: true };
    });
    body.append(el('h3', null, `Sites with ${name}`));
    const rows = members.map(t => ({ x: t, id: t.s, st: t.st }));
    const c = cols('Site');
    body.append(grid({ rows, cols: c, sort: defaultSort(rows, c), onRow: r => openSeries(r.id, name), filter: r => r.id, placeholder: 'Filter sites', limit: 200 }));
    return name + ' in all sites';
  }
})();
