(function () {
  'use strict';
  const D = JSON.parse(document.getElementById('data').textContent);
  const SEV = ['High', 'Medium', 'Low'];
  const PAGE = 300;
  const $ = (s) => document.querySelector(s);
  const esc = (s) => String(s).replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));
  const fmt = (n) => n.toLocaleString('en-US');
  const pct = (a, b) => (b ? Math.round((100 * a) / b) : 100);

  // finding fields: rule, file, line, member, message, snippet, cluster
  const R = 0, FI = 1, LN = 2, MEM = 3, MSG = 4, SN = 5, CL = 6;
  const rules = D.rules.map((r) => ({ id: r[0], cat: r[1], sev: r[2], title: r[3], why: r[4], n: r[5], off: r[6] }));
  const files = D.files.map((f) => ({ path: f[0], abs: f[1], pkg: f[2] }));
  const pkgs = D.pkgs.map((p) => ({ name: p[0], files: p[1], api: p[2], doc: p[3], h: p[4], m: p[5], l: p[6], lines: p[7] }));
  const findings = D.f;

  const state = { sev: [true, true, true], cat: -1, rule: -1, pkg: -1, cluster: -1, q: '', sort: 'sev', asc: true, shown: PAGE, open: new Set() };
  try {
    const saved = JSON.parse(localStorage.getItem('javadoc-audit-sev') || 'null');
    if (Array.isArray(saved) && saved.length === 3) state.sev = saved.map(Boolean);
  } catch (e) { /* no storage */ }

  $('#sub').textContent = D.roots.join(', ') + ' · ' + D.when;
  $('#notes').innerHTML = D.notes.map((n) => '<div>' + esc(n) + '</div>').join('');

  // ---- tiles ----
  const sevCount = [0, 0, 0];
  for (const f of findings) sevCount[rules[f[R]].sev]++;
  const st = D.stats;
  const cov = pct(st.documented, st.api);
  const fileNotes = [fmt(st.files - st.generated) + ' files'];
  if (st.parseErrors) fileNotes.push(fmt(st.parseErrors) + ' with syntax errors');
  if (st.notUtf8) fileNotes.push(fmt(st.notUtf8) + ' not UTF-8');
  let tiles = '<div class="tile"><div class="k">Code lines</div><div class="v">' + fmt(st.codeLines) + '</div><div class="s">'
    + esc(fileNotes.join(' · ')) + '</div></div>';
  tiles += '<div class="tile"><div class="k">API documented</div><div class="v">' + cov + '%</div><div class="s">'
    + fmt(st.documented) + ' of ' + fmt(st.api) + ' ' + esc(D.visibility === 'public' ? 'public' : D.visibility + ' and up') + ' members</div>'
    + '<div class="meter"><i style="width:' + cov + '%"></i></div></div>';
  for (let s = 0; s < 3; s++) {
    tiles += '<div class="tile click" data-sev="' + s + '" title="Show only ' + SEV[s].toLowerCase() + ' findings"><div class="k"><span class="dot sev' + s + '"></span> ' + SEV[s]
      + '</div><div class="v">' + fmt(sevCount[s]) + '</div><div class="s">' + esc(['wrong or misleading', 'broken, placeholder or misplaced', 'missing and housekeeping'][s]) + '</div></div>';
  }
  $('#tiles').innerHTML = tiles;
  document.querySelectorAll('.tile[data-sev]').forEach((t) => t.addEventListener('click', () => {
    const s = +t.dataset.sev;
    state.sev = [s === 0, s === 1, s === 2];
    state.rule = -1; state.cat = -1;
    update(true);
  }));

  // ---- project ----
  const types = st.classes + st.enums + st.records;
  const items = [
    ['Packages', st.packages, ''],
    ['Files', st.files - st.generated, fmt(Math.round(st.codeLines / Math.max(1, st.files - st.generated))) + ' code lines each'],
    ['Code lines', st.codeLines, 'of ' + fmt(st.lines) + ' lines'],
    ['Comment lines', st.commentLines, pct(st.commentLines, st.codeLines) + '% of the code lines'],
    ['Javadoc lines', st.javadocLines, fmt(st.javadocs) + ' javadoc comments'],
    ['Blank lines', st.blankLines, ''],
    ['Classes', st.classes, ''],
    ['Interfaces', st.interfaces, ''],
    ['Enums', st.enums, fmt(st.enumConstants) + ' constants', true],
    ['Records', st.records, '', true],
    ['Annotation types', st.annotations, '', true],
    ['Methods', st.methods, types ? (st.methods / types).toFixed(1) + ' per class' : ''],
    ['Constructors', st.constructors, ''],
    ['Fields', st.fields, ''],
  ];
  $('#projectStats').innerHTML = items.filter((x) => !x[3] || x[1] > 0).map((x) => '<div class="stat"><div class="k">' + esc(x[0])
    + '</div><div class="v">' + fmt(x[1]) + '</div>' + (x[2] ? '<div class="s">' + esc(x[2]) + '</div>' : '') + '</div>').join('');
  $('#projectNote').textContent = st.generated ? fmt(st.generated) + ' generated ' + (st.generated === 1 ? 'file' : 'files') + ' left out' : '';

  // ---- rules ----
  function renderRules() {
    const showEmpty = $('#showEmpty').checked;
    const max = Math.max(1, ...rules.map((r) => r.n));
    let h = '<table><tbody>';
    D.cats.forEach((c, ci) => {
      const rs = rules.map((r, i) => [r, i]).filter(([r]) => r.cat === ci && (showEmpty || r.n > 0 || r.off));
      if (!rs.length) return;
      const total = rs.reduce((a, [r]) => a + r.n, 0);
      h += '<tr class="cat-row click" data-cat="' + ci + '"><td colspan="2"><span class="t">' + esc(c[1]) + '</span> <span class="w">' + esc(c[2])
        + '</span></td><td class="num">' + fmt(total) + '</td></tr>';
      rs.sort((a, b) => (a[0].off - b[0].off) || a[0].sev - b[0].sev || b[0].n - a[0].n);
      for (const [r, i] of rs) {
        const tip = r.off ? 'Turned off. Turn it on again with --enable ' + r.id : r.why + ' (turn off: --disable ' + r.id + ')';
        h += '<tr class="rule-row' + (r.off ? ' off' : ' click') + (r.n ? '' : ' zero') + '"' + (r.off ? '' : ' data-rule="' + i + '"') + ' title="' + esc(tip) + '">'
          + '<td><span class="dot sev' + r.sev + '"></span> ' + esc(r.title) + ' <span class="rid">' + esc(r.id) + '</span>'
          + '<div class="why">' + esc(r.why) + '</div></td>'
          + '<td style="width:22%">' + (r.off ? '' : '<div class="bar"><i class="sev' + r.sev + '" style="width:' + (100 * r.n / max) + '%"></i></div>') + '</td>'
          + '<td class="num">' + (r.off ? '<span class="off-tag">off</span>' : fmt(r.n)) + '</td></tr>';
      }
    });
    $('#rules').innerHTML = h + '</tbody></table>';
    document.querySelectorAll('#rules tr[data-rule]').forEach((tr) => tr.addEventListener('click', () => {
      state.rule = +tr.dataset.rule; state.cat = -1; state.sev = [true, true, true];
      update(true);
    }));
    document.querySelectorAll('#rules tr[data-cat]').forEach((tr) => tr.addEventListener('click', () => {
      state.cat = +tr.dataset.cat; state.rule = -1; state.sev = [true, true, true];
      update(true);
    }));
  }
  $('#showEmpty').addEventListener('change', renderRules);
  renderRules();

  // ---- packages ----
  const pkgSort = { key: 'issues', asc: false };
  function renderPackages() {
    const q = $('#pkgFilter').value.trim().toLowerCase();
    const key = pkgSort.key;
    const val = (p) => key === 'name' ? p.name : key === 'cov' ? (p.api ? p.doc / p.api : 2) : key === 'issues' ? p.h * 1e6 + p.m * 1e3 + p.l : p[key];
    const list = pkgs.map((p, i) => [p, i]).filter(([p]) => !q || p.name.toLowerCase().includes(q));
    list.sort((a, b) => {
      const x = val(a[0]), y = val(b[0]);
      const c = typeof x === 'string' ? x.localeCompare(y) : x - y;
      return pkgSort.asc ? c : -c;
    });
    const head = [['name', 'Package', ''], ['files', 'Files', 'num'], ['lines', 'Code lines', 'num'], ['api', 'API', 'num'], ['cov', 'Documented', ''], ['h', 'High', 'num'], ['m', 'Med', 'num'], ['l', 'Low', 'num']];
    let h = '<table><thead><tr>' + head.map(([k, t, c]) => '<th data-k="' + k + '" class="' + c + (pkgSort.key === k ? ' sorted' + (pkgSort.asc ? ' asc' : '') : '') + '" style="cursor:pointer">' + t + '</th>').join('') + '</tr></thead><tbody>';
    for (const [p, i] of list.slice(0, 400)) {
      const c = pct(p.doc, p.api);
      h += '<tr class="click" data-pkg="' + i + '"><td class="member">' + esc(p.name || '(default package)') + '</td><td class="num">' + fmt(p.files)
        + '</td><td class="num">' + fmt(p.lines) + '</td><td class="num">' + fmt(p.api) + '</td><td>' + (p.api ? '<span class="cov"><i style="width:' + c + '%"></i></span>' + c + '%' : '<span class="muted">–</span>')
        + '</td><td class="num">' + (p.h || '') + '</td><td class="num">' + (p.m || '') + '</td><td class="num">' + (p.l || '') + '</td></tr>';
    }
    if (list.length > 400) h += '<tr><td colspan="8" class="muted">' + fmt(list.length - 400) + ' more: filter to find them</td></tr>';
    $('#packages').innerHTML = h + '</tbody></table>';
    document.querySelectorAll('#packages th[data-k]').forEach((th) => th.addEventListener('click', () => {
      const k = th.dataset.k;
      if (pkgSort.key === k) pkgSort.asc = !pkgSort.asc; else { pkgSort.key = k; pkgSort.asc = k === 'name' || k === 'cov'; }
      renderPackages();
    }));
    document.querySelectorAll('#packages tr[data-pkg]').forEach((tr) => tr.addEventListener('click', () => {
      state.pkg = +tr.dataset.pkg;
      update(true);
    }));
  }
  $('#pkgFilter').addEventListener('input', renderPackages);
  renderPackages();

  // ---- copied descriptions ----
  function renderClusters() {
    if (!D.clusters.length) {
      $('#clusterCard').style.display = 'none';
      return;
    }
    const order = D.clusters.map((c, i) => i).sort((a, b) => D.clusters[b][1] - D.clusters[a][1]);
    $('#clusterNote').textContent = fmt(D.clusters.length) + ' descriptions shared by members with different names';
    let h = '<table class="clusters"><tbody>';
    for (const i of order.slice(0, 25)) {
      h += '<tr class="click" data-cl="' + i + '"><td class="n num">' + D.clusters[i][1] + '×</td><td>' + esc(D.clusters[i][0]) + '</td></tr>';
    }
    if (order.length > 25) h += '<tr><td></td><td class="muted">' + fmt(order.length - 25) + ' more: filter the findings by the rule "Copied description"</td></tr>';
    $('#clusters').innerHTML = h + '</tbody></table>';
    document.querySelectorAll('#clusters tr[data-cl]').forEach((tr) => tr.addEventListener('click', () => {
      state.cluster = +tr.dataset.cl;
      update(true);
    }));
  }
  renderClusters();

  // ---- filters ----
  $('#sevChips').innerHTML = SEV.map((s, i) => '<span class="chip" data-s="' + i + '"><span class="dot sev' + i + '"></span>' + s + '</span>').join('');
  document.querySelectorAll('#sevChips .chip').forEach((c) => c.addEventListener('click', () => {
    const i = +c.dataset.s;
    state.sev[i] = !state.sev[i];
    if (!state.sev.some(Boolean)) state.sev = [true, true, true];
    update(false);
  }));
  $('#catSel').innerHTML = '<option value="-1">All categories</option>' + D.cats.map((c, i) => '<option value="' + i + '">' + esc(c[1]) + '</option>').join('');
  $('#catSel').addEventListener('change', (e) => { state.cat = +e.target.value; state.rule = -1; update(false); });
  $('#ruleSel').addEventListener('change', (e) => { state.rule = +e.target.value; update(false); });
  let qTimer = 0;
  $('#q').addEventListener('input', (e) => {
    clearTimeout(qTimer);
    qTimer = setTimeout(() => { state.q = e.target.value.trim().toLowerCase(); update(false); }, 150);
  });
  document.querySelectorAll('table.findings th[data-sort]').forEach((th) => th.addEventListener('click', () => {
    const k = th.dataset.sort;
    if (state.sort === k) state.asc = !state.asc; else { state.sort = k; state.asc = true; }
    update(false);
  }));
  $('#more').addEventListener('click', () => { state.shown += PAGE * 2; renderRows(); });

  function ruleOptions() {
    const list = rules.map((r, i) => [r, i]).filter(([r]) => r.n > 0 && (state.cat < 0 || r.cat === state.cat));
    $('#ruleSel').innerHTML = '<option value="-1">All rules</option>' + list.map(([r, i]) => '<option value="' + i + '"' + (i === state.rule ? ' selected' : '') + '>'
      + esc(r.title) + ' (' + fmt(r.n) + ')</option>').join('');
  }

  function activeChips() {
    let h = '';
    if (state.pkg >= 0) h += '<span class="chip" data-clear="pkg">package ' + esc(pkgs[state.pkg].name || '(default)') + ' <span class="x">✕</span></span> ';
    if (state.cluster >= 0) h += '<span class="chip" data-clear="cluster">copied: ' + esc(D.clusters[state.cluster][0].slice(0, 40)) + '… <span class="x">✕</span></span>';
    $('#active').innerHTML = h;
    document.querySelectorAll('#active .chip').forEach((c) => c.addEventListener('click', () => {
      state[c.dataset.clear] = -1;
      update(false);
    }));
  }

  let current = [];
  function filter() {
    const q = state.q;
    current = [];
    for (let i = 0; i < findings.length; i++) {
      const f = findings[i];
      const r = rules[f[R]];
      if (!state.sev[r.sev]) continue;
      if (state.rule >= 0 && f[R] !== state.rule) continue;
      if (state.cat >= 0 && r.cat !== state.cat) continue;
      if (state.pkg >= 0 && files[f[FI]].pkg !== state.pkg) continue;
      if (state.cluster >= 0 && f[CL] !== state.cluster) continue;
      if (q && !(files[f[FI]].path.toLowerCase().includes(q) || f[MEM].toLowerCase().includes(q) || f[MSG].toLowerCase().includes(q)
        || r.title.toLowerCase().includes(q))) continue;
      current.push(i);
    }
    const dir = state.asc ? 1 : -1;
    const byPath = (a, b) => {
      const fa = findings[a], fb = findings[b];
      return files[fa[FI]].path.localeCompare(files[fb[FI]].path) || fa[LN] - fb[LN];
    };
    const cmp = {
      sev: (a, b) => rules[findings[a][R]].sev - rules[findings[b][R]].sev || findings[a][R] - findings[b][R],
      rule: (a, b) => rules[findings[a][R]].title.localeCompare(rules[findings[b][R]].title),
      path: () => 0,
      member: (a, b) => findings[a][MEM].localeCompare(findings[b][MEM]),
    }[state.sort];
    current.sort((a, b) => dir * cmp(a, b) || byPath(a, b));
  }

  function link(f) {
    const file = files[f[FI]];
    if (!file.abs) return null;
    if (D.link === 'file') return 'file://' + (file.abs.startsWith('/') ? '' : '/') + encodeURI(file.abs);
    return D.link.replace('{path}', encodeURI(file.abs)).replace('{line}', String(Math.max(1, f[LN])));
  }

  function renderRows() {
    const rows = [];
    for (const i of current.slice(0, state.shown)) {
      const f = findings[i];
      const r = rules[f[R]];
      const file = files[f[FI]];
      const slash = file.path.lastIndexOf('/');
      const dir = file.path.slice(0, slash + 1), name = file.path.slice(slash + 1);
      const href = link(f);
      const loc = '<span class="d">' + esc(dir) + '</span>' + esc(name) + (f[LN] > 0 ? ':' + f[LN] : '');
      rows.push('<tr class="click" data-i="' + i + '"><td><span class="dot sev' + r.sev + '" title="' + SEV[r.sev] + '"></span></td>'
        + '<td class="rule-name" title="' + esc(r.why) + '">' + esc(r.title) + '</td>'
        + '<td class="loc">' + (href ? '<a href="' + esc(href) + '" title="Open the file">' + loc + '</a>' : loc) + '</td>'
        + '<td class="member">' + esc(f[MEM]) + '</td><td>' + esc(f[MSG]) + '</td></tr>');
      if (state.open.has(i)) rows.push(detail(f, r));
    }
    $('#rows').innerHTML = rows.join('') || '<tr><td colspan="5" class="muted">No findings match.</td></tr>';
    $('#more').style.display = current.length > state.shown ? '' : 'none';
    $('#more').textContent = 'Show more (' + fmt(current.length - state.shown) + ' left)';
  }

  function detail(f, r) {
    const snip = f[SN] >= 0 ? D.snips[f[SN]] : '';
    return '<tr class="detail"><td></td><td colspan="4"><div class="why-line">' + esc(r.why)
      + ' <span class="rid" title="Turn this rule off with --disable ' + esc(r.id) + '">' + esc(r.id) + '</span></div>'
      + (snip ? '<pre>' + esc(snip) + '</pre>' : '') + '</td></tr>';
  }

  $('#rows').addEventListener('click', (e) => {
    if (e.target.closest('a')) return;
    const tr = e.target.closest('tr[data-i]');
    if (!tr) return;
    const i = +tr.dataset.i;
    if (state.open.has(i)) state.open.delete(i); else state.open.add(i);
    renderRows();
  });

  function update(scroll) {
    state.shown = PAGE;
    try { localStorage.setItem('javadoc-audit-sev', JSON.stringify(state.sev)); } catch (e) { /* no storage */ }
    document.querySelectorAll('#sevChips .chip').forEach((c) => c.classList.toggle('off', !state.sev[+c.dataset.s]));
    $('#catSel').value = String(state.cat);
    ruleOptions();
    $('#ruleSel').value = String(state.rule);
    activeChips();
    document.querySelectorAll('table.findings th[data-sort]').forEach((th) => {
      th.classList.toggle('sorted', th.dataset.sort === state.sort);
      th.classList.toggle('asc', th.dataset.sort === state.sort && !state.asc);
    });
    filter();
    $('#count').textContent = fmt(current.length) + ' of ' + fmt(findings.length);
    renderRows();
    if (scroll) $('#findingsCard').scrollIntoView({ behavior: 'smooth', block: 'start' });
  }

  update(false);
})();
