// ---------------------------------------------------------------- shared by both views
/** Charts from the layout the checks declared. {@code getSeries(key)} gives {v} or {v,lo,hi} or {t,v}, or null. */
function layoutCharts(parent, defs, getSeries, baseT, group, markers){
  var grid=h('div','charts'); parent.appendChild(grid);
  defs.forEach(function(def){
    var series=[];
    def.series.forEach(function(sd){ var s=getSeries(sd.key); if(s) series.push(Object.assign({name:sd.name, slot:sd.slot, dash:sd.dash}, s)); });
    if(!series.length) return;
    var host=h('div','chart'); grid.appendChild(host);
    new TimeChart(host, {title:def.title, unit:def.unit, series:series}, baseT, group, markers);
  });
}
/** The detail tables, each in a fold whose summary says how many rows it has and how many are behind findings. */
function tablesGrid(parent, list){
  var fl=folds(parent);
  list.forEach(function(t){
    var opts={noTitle:true};
    if(t.rows.length>25) opts.per=20;   // long tables page instead of scrolling
    if(t.runCol) opts.onRow=function(r){ openRun(r[r.length-1]); };
    var n=t.total!=null? t.total : t.rows.length;
    fold(fl, t.title, n? fv('int',n)+' row'+(n===1?'':'s') : 'nothing found', t.markCounts || markCounts(t.marks), function(body){ body.appendChild(table(t, opts)); });
  });
}

/**
 * Application code: the call tree and the method table, each in a fold. Methods behind a finding are marked in
 * both; clicking a method row opens the call tree and finds the method in it.
 */
function codeFolds(V, flame, methodSpec, methodMarks){
  var fl=folds(V), calls=null, rows=methodSpec? methodSpec.rows : [];
  var marks=rows.map(function(r){ return methodMarks && methodMarks[r[0]] || null; });
  var tree=fold(fl, 'Call tree', 'by endpoint or thread group, then the application methods; tree or flame graph', markCounts(Object.keys(methodMarks||{}).map(function(k){ return methodMarks[k]; })),
    function(body){ var fw=h('div','flame-wrap'); body.appendChild(fw); calls=new CallTreeView(fw, flame, {marks:methodMarks}); });
  if(!methodSpec) return;
  methodSpec.marks=marks;
  fold(fl, methodSpec.title, fv('int',rows.length)+' methods', markCounts(marks), function(body){
    body.appendChild(table(methodSpec, {noTitle:true, sortCol:1, per:20, onRow:function(x){ tree.openNow(); calls.search(x[0]); tree.scrollIntoView({behavior:'smooth', block:'start'}); }}));
  });
}

// ---------------------------------------------------------------- all runs
function buildAll(){
  var V=allView;
  var banner=h('div','banner all'); var bl=h('div');
  bl.appendChild(h('div','scope','Scope: all runs'));
  bl.appendChild(h('div','what',NR+' run'+(NR>1?'s':'')+' · '+tFull(D.from)+' – '+tFull(D.to)+' · '+dur(D.to-D.from)));
  bl.appendChild(h('div','meta',D.files+' file'+(D.files===1?'':'s')+' ('+bytes(D.bytes)+'), '+D.snapshots.toLocaleString('en-US')+' snapshots · application code '+D.appPackage+'* · charts in your browser’s time zone, texts in '+D.zone+' · generated '+tFull(D.generated)));
  banner.appendChild(bl); V.appendChild(banner);
  if(D.ignoredCount) V.appendChild(h('p','meta',D.ignoredCount+' file(s) with "trend" in the name were ignored because they do not match trend<yyyyMMdd-HHmmss>[_<split>].trend: '+D.ignored.join(', ')+(D.ignoredCount>D.ignored.length?' …':'')));

  latestRunCard(V);
  atAGlance(V);

  sec(V,'a-findings','All findings, by kind','Every run. Open a group to see each occurrence and open its run.');
  findingGroups(V);

  if(NR>1){
    sec(V,'a-byrun','Run by run','One point per run, in start order; a slope here is a change from restart to restart. Click a point to open that run.');
    var g1=h('div','charts'); V.appendChild(g1);
    runChartSpecs().forEach(function(spec){ var host=h('div','chart'); g1.appendChild(host); new RunChart(host, spec); });
  }

  // the same charts as in one run, over all runs
  var TL=D.timeline, grp=new ZoomGroup(TL.t[0], TL.t[TL.t.length-1], TL.segments);
  var mk=RUNS.map(function(r){ return {t:Math.max(r.start, r.firstTs||r.start), label:'Start '+tFull(r.start)}; });
  function gs(key){ var p=TL.points[key]; if(p) return {t:p.t, v:p.v}; var s=TL.series[key]; return s? {v:s.v, lo:s.lo, hi:s.hi} : null; }
  sec(V,'a-mem','Memory & GC','All runs on one time axis, the same charts as for one run. Long periods without samples are shortened to a break (//). The band shows min–max where many samples share a pixel. Drag to zoom; all charts in this view follow.');
  V.appendChild(zoomBar(grp));
  layoutCharts(V, D.layout.memory, gs, TL.t, grp, mk);
  heapByUptime(V);
  sec(V,'a-thr','Threads & CPU');
  layoutCharts(V, D.layout.threads, gs, TL.t, grp, mk);

  sec(V,'a-code','Application code ('+D.appPackage+'*), all runs','Call paths and methods summed over every run. Total = share of the selected measure in a branch, self = in the method itself. “Per run” is a method’s share of working application threads in each run; “Change” compares the first and last quarter of the runs. Samples are minutes apart, so everything here counts what threads were doing at the moment of each sample, never how long it lasted. CPU is estimated: a thread’s CPU since the previous sample is credited to where it was at the sample, which evens out over many samples.');
  var GM=D.global.methods;
  codeFolds(V, D.global.flame, GM && {title:'Application methods, all runs', note:'Working = share of working application thread samples (RUNNABLE, BLOCKED or waiting for a held lock) with the method on the stack; self = it is the deepest application method. Click a row to find it in the call tree.',
      cols:[{name:'Method',fmt:'code'},{name:'Working',fmt:'share'},{name:'Self',fmt:'share'},{name:'CPU incl. (est.)',fmt:'ms'},{name:'CPU share (est.)',fmt:'share'},{name:'Waiting',fmt:'int'},{name:'Per run',fmt:'spark'},{name:'Change',fmt:'pp'}], rows:GM.rows}, GM && GM.marks);
  sec(V,'a-details','Details, all runs');
  tablesGrid(V, D.global.tables);

  sec(V,'a-runs','Runs','Click a row to open the run.');
  runsTable(V);
}

/** A short "see me" for the latest run; the full rundown is in the run itself. */
function latestRunCard(V){
  var li=NR-1;
  sec(V,'a-latest','Latest run');
  var card=h('div','card seeme'); V.appendChild(card);
  var lh=h('div','focus-head'), lt=h('div');
  lt.appendChild(h('b',null,'Started '+tFull(LAST.start)));
  lt.appendChild(h('span','meta',' · sampled for '+dur(LAST.end-(LAST.firstTs||LAST.start))+', until '+tFull(LAST.end)+(LAST.truncated? ' (last file ends mid-snapshot)' : '')));
  lh.appendChild(lt); var ob=h('button','btn','Open the latest run ›'); ob.onclick=function(){ openRun(LAST.key); }; lh.appendChild(ob); card.appendChild(lh);
  var before=[];
  if(M(LAST,'gapBefore')!=null) before.push('no samples for '+dur(M(LAST,'gapBefore'))+' before it started');
  if(NR>1 && RUNS[li-1].ended.bad) before.push('the run before it ended: '+ending(li-1));
  if(before.length) card.appendChild(h('div','meta',before.join(' · ')));
  // the open problems, as in the summary
  var S=D.summary, ul=h('ul','sl');
  S.open.slice(0,5).forEach(function(p){
    var f=D.findings[p.finding], row=h('li'); row.appendChild(sevBadge(p.sev));
    var t=h('button','t',f.title); t.title='Open in the run'; t.onclick=function(){ openFinding(f); }; row.appendChild(t);
    if(p.status!=='PRESENT') row.appendChild(h('span','rec seen', p.status==='SMALLER'? 'now small or uncertain' : p.status==='COMES_BACK'? 'comes and goes' : 'not settled'));
    ul.appendChild(row);
  });
  if(S.open.length) card.appendChild(ul); else card.appendChild(h('p','muted',S.lead));
  if(S.open.length>5){ var mb=h('button','runlink',(S.open.length-5)+' more in the summary ›'); mb.onclick=function(){ showSummary(); }; card.appendChild(mb); }
}

/** How the runs ended, and the run map. */
function atAGlance(V){
  sec(V,'a-glance','At a glance','The whole period: how the runs ended, and a map of every run. How the numbers developed is under “Run by run”.');
  var counts={CRITICAL:0,WARNING:0,INFO:0}; D.findings.forEach(function(f){ counts[f.sev]++; });
  var upt=RUNS.map(function(r){ return r.end-r.start; }).sort(function(a,b){ return a-b; });
  tiles(V,[
    {label:'Restarts', value:D.summary.restarts, fmt:'int', sub:D.summary.ends||null},
    {label:'Time with samples', value:D.summary.sampledMs, fmt:'dur', sub:'of '+dur(D.summary.spanMs)+' from the first start to the last sample'},
    {label:'Median uptime', value:upt[Math.floor(upt.length/2)], fmt:'dur', sub:'longest '+dur(upt[upt.length-1])},
    {label:'Findings', value:counts.CRITICAL+counts.WARNING, fmt:'int', sub:counts.CRITICAL+' critical · '+counts.WARNING+' warnings'}
  ]);
  var sm=h('div','chart'); V.appendChild(sm); new RunStrip(sm);
}

function findingGroups(V){
  if(!D.findings.length){ V.appendChild(h('p','muted','Nothing stood out.')); return; }
  var groups={}, order=[];
  D.findings.forEach(function(f){ var g=groups[f.kind]; if(!g){ g=groups[f.kind]={kind:f.kind, list:[], sev:f.sev, runs:{}}; order.push(g); } g.list.push(f); g.runs[f.runKey]=1; if(SEVR[f.sev]<SEVR[g.sev]) g.sev=f.sev; });
  order.forEach(function(g){ g.inLatest=!!g.runs[LAST.key]; });
  order.sort(function(a,b){ return SEVR[a.sev]-SEVR[b.sev] || (b.inLatest-a.inLatest) || b.list.length-a.list.length; });
  var chips=h('div','chips'), wrap=h('div','fgroups'), active='ALL';
  ['ALL','CRITICAL','WARNING','INFO'].forEach(function(s){
    var n = s==='ALL'? order.length : order.filter(function(g){ return g.sev===s; }).length;
    var b=h('button',null,(s==='ALL'?'All':s.charAt(0)+s.slice(1).toLowerCase())+' ('+n+')');
    b.setAttribute('aria-pressed', s===active); b.onclick=function(){ active=s; Array.prototype.forEach.call(chips.children,function(x){ x.setAttribute('aria-pressed', x===b); }); render(); };
    chips.appendChild(b);
  });
  V.appendChild(chips); V.appendChild(wrap);
  function render(){
    wrap.textContent='';
    order.filter(function(g){ return active==='ALL' || g.sev===active; }).forEach(function(g){
      var nr=Object.keys(g.runs).length, d=h('details','fg'), s=h('summary'); s.appendChild(sevBadge(g.sev));
      var t2=h('div'); t2.appendChild(h('b',null,kindLabel(g.kind))); t2.appendChild(h('span','cnt',g.list.length+' time'+(g.list.length>1?'s':'')+' in '+nr+' of '+nRuns(NR)));
      if(g.inLatest) t2.appendChild(h('span','rec recurring','in the latest run'));
      s.appendChild(t2);
      var ex=g.list.slice().sort(function(a,b){ return SEVR[a.sev]-SEVR[b.sev] || runIdx(b.runKey)-runIdx(a.runKey); })[0];
      s.appendChild(h('div','d','e.g. '+ex.title+' (run '+ex.run+')'));
      d.appendChild(s);
      var ul=h('ul');
      d.addEventListener('toggle', function(){ if(!d.open || ul.childNodes.length) return;
        g.list.slice().sort(function(a,b){ return runIdx(b.runKey)-runIdx(a.runKey); }).slice(0,300).forEach(function(f){ var li=h('li'), t=h('div'); t.appendChild(h('b',null,f.title)); t.appendChild(runLinkBtn(f.runKey)); li.appendChild(t); findingBody(li, f); ul.appendChild(li); });
        if(g.list.length>300) ul.appendChild(h('li','muted','… and '+(g.list.length-300)+' more'));
      });
      d.appendChild(ul); wrap.appendChild(d);
    });
  }
  render();
}

/** All runs; the metric columns come from the checks (metrics with a column header). */
function runsTable(V){
  var mcols=D.metrics.filter(function(m){ return m.column; });
  var cols=[{name:'Started',fmt:'text'}].concat(mcols.map(function(m){ return {name:m.column, fmt:m.unit}; }),
      [{name:'Critical',fmt:'int'},{name:'Warnings',fmt:'int'},{name:'Ended',fmt:'text'}]);
  var iCrit=1+mcols.length, iWarn=iCrit+1, iEnd=iCrit+2, iKey=iCrit+3;
  var iDown=1+mcols.findIndex(function(m){ return m.id==='gapBefore'; });
  var allRows=RUNS.map(function(r,i){ var c=byRun[r.key]||{CRITICAL:0,WARNING:0};
    return [tFull(r.start)].concat(mcols.map(function(m){ return M(r,m.id); }), [c.CRITICAL, c.WARNING, ending(i), r.key]); });
  var t=table({title:'All runs', cols:cols, rows:allRows},
    {per:25, sortCol:0, onRow:function(r){ openRun(r[iKey]); },
     cell:function(i,v){ return (i===iCrit||i===iWarn) && !v? '' : fv(cols[i].fmt, v); }});
  var runFilter=h('div','chips'); V.appendChild(runFilter);
  V.appendChild(t);
  var filters=[['All',function(){ return true; }],['With critical',function(r){ return r[iCrit]>0; }],['With warnings',function(r){ return r[iWarn]>0; }],
    ['Ended badly',function(r){ return RUNS[runIdx(r[iKey])].ended.bad; }]];
  if(iDown>0) filters.push(['No samples for 30 min or more before',function(r){ return r[iDown]!=null && r[iDown]>=1800000; }]);
  filters.forEach(function(f,i){
    var b=h('button',null,f[0]); b.setAttribute('aria-pressed', i===0);
    b.onclick=function(){ Array.prototype.forEach.call(runFilter.children,function(x){ x.setAttribute('aria-pressed', x===b); }); t.refresh(allRows.filter(f[1])); };
    runFilter.appendChild(b);
  });
}

// ---------------------------------------------------------------- run map: one bar per run, coloured by its worst finding
/** Every run as a bar on a time axis, coloured by its worst problem; gaps are time without samples. opt.title replaces "Run map". */
function RunStrip(host, opt){ this.host=host; this.opt=opt||{}; drawables.push(this); this.draw(); }
/** Critical and warning problems of a run (events such as restarts left out). */
function runProblems(key){
  var c={CRITICAL:0, WARNING:0}; ((byRun[key]||{}).list||[]).forEach(function(f){ if(!EVENT[f.kind] && c[f.sev]!=null) c[f.sev]++; }); return c;
}
RunStrip.prototype.draw=function(){
  var host=this.host; host.textContent='';
  var head=h('div','chart-head'); head.appendChild(h('h4',null,this.opt.title||'Run map'));
  var lg=h('div','legend');
  [['var(--critical)','critical problems'],['var(--warning)','warnings'],['var(--flame-app)','no problems'],['var(--muted)','too short to judge (under 2 h)'],['var(--text)','ended badly: full heap, deadlock, hung or abruptly (end mark)']].forEach(function(x){ var it=h('span','lg-item'), k=h('span','lg-box'); k.style.setProperty('--c',x[0]); it.appendChild(k); it.appendChild(document.createTextNode(x[1])); lg.appendChild(it); });
  head.appendChild(lg); host.appendChild(head);
  host.appendChild(h('p','note','Each bar is one run from its first to its last sample; gaps are time without samples (long ones are shortened). Hover for details, click to open the run.'));
  var box=h('div','plot'); host.appendChild(box);
  var W=Math.max(280, Math.floor(box.getBoundingClientRect().width)), H=60, m={l:8,r:8,t:6,b:22}, pw=W-m.l-m.r;
  var t0=RUNS[0].firstTs||RUNS[0].start, t1=LAST.end, sc=timeScale(t0,t1,RUNS.map(function(r){ return [r.firstTs||r.start, r.end]; }));
  function X(t){ return m.l+sc.v(t)/sc.total*pw; }
  var svg=sv('svg',{viewBox:'0 0 '+W+' '+H, width:W, height:H, role:'img'}); svg.setAttribute('aria-label','Run map');
  var lastX=-1e9;
  sc.segs.forEach(function(sg){ var x=X(sg[0]); if(x-lastX<70) return; lastX=x; var tx=sv('text',{x:x,y:H-6,'class':'tick'}); tx.textContent=tDay(sg[0]); svg.appendChild(tx); });
  sc.gaps.forEach(function(gp){ var x=m.l+gp.at/sc.total*pw, y=m.t+14; var br=sv('path',{d:'M'+(x-4)+' '+(y+6)+'L'+(x)+' '+(y-6)+'M'+(x+1)+' '+(y+6)+'L'+(x+5)+' '+(y-6),'class':'axis'}); svg.appendChild(br); });
  var tip=h('div','tip'); tip.hidden=true;
  RUNS.forEach(function(r,i){
    var a=X(r.firstTs||r.start), b=X(r.end), w=Math.max(2,b-a-1), c=runProblems(r.key);
    var col=c.CRITICAL? 'var(--critical)' : c.WARNING? 'var(--warning)' : r.end-(r.firstTs||r.start)<7200000? 'var(--muted)' : 'var(--flame-app)';
    var g=sv('g',{'class':'pick'});
    var rc=sv('rect',{x:a.toFixed(1),y:m.t,width:w.toFixed(1),height:28,rx:2}); rc.style.fill=col; g.appendChild(rc);
    var e=ending(i); if(r.ended.bad){ var ee=sv('rect',{x:(a+w-Math.min(3,w/2)).toFixed(1),y:m.t,width:Math.min(3,w/2).toFixed(1),height:28}); ee.style.fill='var(--text)'; g.appendChild(ee); }
    var hit=sv('rect',{x:(a-2).toFixed(1),y:0,width:(w+4).toFixed(1),height:H-m.b,fill:'transparent'}); g.appendChild(hit);
    g.addEventListener('pointermove', function(ev){
      tip.textContent=''; tip.appendChild(h('div','tip-time','Run started '+tFull(r.start)));
      var down=M(r,'gapBefore');
      [['Ran',dur(r.end-r.start)],['Ended',e],['Gap before',down!=null? dur(down) : '–'],['Problems',c.CRITICAL+' critical, '+c.WARNING+' warning'+(c.WARNING===1?'':'s')]].forEach(function(x){ var rr=h('div','tip-row'); rr.appendChild(h('span','tip-name',x[0])); rr.appendChild(h('b',null,x[1])); tip.appendChild(rr); });
      tip.hidden=false; var bb=svg.getBoundingClientRect(), px=(ev.clientX-bb.left), tw=tip.offsetWidth; tip.style.left=(px+14+tw>bb.width? Math.max(0,px-14-tw) : px+14)+'px';
    });
    g.addEventListener('pointerleave', function(){ tip.hidden=true; });
    g.addEventListener('click', function(){ openRun(r.key); });
    svg.appendChild(g);
  });
  box.appendChild(svg); box.appendChild(tip);
};

/**
 * The charts of "Run by run": one per metric, except metrics that share a chart (same group): lines on one axis,
 * a bar per run from one metric to another (range), and numbers only shown in the tooltip.
 */
function runChartSpecs(){
  var specs=[], byGroup={};
  D.metrics.forEach(function(m){
    if(!m.chart && !m.group) return;
    var get=function(r){ return M(r,m.id); };
    if(!m.group){ specs.push({title:m.title, unit:m.unit, get:get}); return; }
    var g=byGroup[m.group];
    if(!g){ g=byGroup[m.group]={title:m.group, unit:null, series:[], range:{}, tips:[]}; specs.push(g); }
    if(m.tooltipOnly){ g.tips.push({name:m.series, unit:m.unit, get:get}); return; }
    g.unit=g.unit||m.unit;
    if(m.range) g.range[m.range]={name:m.series, get:get};
    else g.series.push({name:m.series, get:get});
  });
  specs.forEach(function(g){
    if(!g.range) return;
    if(!(g.range.from && g.range.to)) g.range=null;
    g.series.forEach(function(s,i){ s.color='var(--s'+(i+1)+')'; });
  });
  return specs;
}

// ---------------------------------------------------------------- live heap by uptime
/** The live heap (floor) of every run against its uptime: a leak climbs the same line in every run, a cache flattens at the same height. */
function heapByUptime(V){
  var p=D.timeline.points.floor; if(!p || NR<2) return;
  var lines=[], ri=0, cur=null;
  for(var i=0;i<p.t.length;i++){
    var t=p.t[i], v=p.v[i]; if(v==null) continue;
    while(ri<NR-1 && t>RUNS[ri].end) ri++;
    var r=RUNS[ri];
    if(!cur || cur.i!==ri){ cur={i:ri, key:r.key, pts:[]}; lines.push(cur); }
    cur.pts.push([Math.max(0,t-r.start), v]);
  }
  lines=lines.filter(function(l){ return l.pts.length>1; });
  if(lines.length<2) return;
  var g=h('div','charts'); V.appendChild(g); var c=h('div','chart'); g.appendChild(c);
  new UptimeChart(c, {title:'Old generation after GC by uptime (at most this is live), one line per run', lines:lines,
    note:'A leak climbs the same line in every run; a cache or data loaded at start levels off at the same height. Click a line to open its run.'});
}
function UptimeChart(host, spec){ this.host=host; this.spec=spec; drawables.push(this); this.draw(); }
UptimeChart.prototype.draw=function(){
  var spec=this.spec, host=this.host; host.textContent='';
  var head=h('div','chart-head'); head.appendChild(h('h4',null,spec.title));
  var lg=h('div','legend'); [['var(--s1)','latest run'],['var(--critical)','ended with a full heap'],['var(--muted)','other runs']].forEach(function(x){ var it=h('span','lg-item'), k=h('span','lg-box'); k.style.setProperty('--c',x[0]); it.appendChild(k); it.appendChild(document.createTextNode(x[1])); lg.appendChild(it); });
  head.appendChild(lg); host.appendChild(head);
  if(spec.note) host.appendChild(h('p','sec-note',spec.note));
  var box=h('div','plot'); host.appendChild(box);
  var W=Math.max(280, Math.floor(box.getBoundingClientRect().width)), H=220, m={l:64,r:12,t:10,b:24}, pw=W-m.l-m.r, ph=H-m.t-m.b, xmax=1, ymax=1;
  spec.lines.forEach(function(l){ l.pts.forEach(function(q){ if(q[0]>xmax) xmax=q[0]; if(q[1]>ymax) ymax=q[1]; }); });
  var yt=yTicks(0,ymax,'bytes'), yhi=yt[yt.length-1], xs=durStep(xmax/6);
  function X(u){ return m.l+u/xmax*pw; } function Y(v){ return m.t+(1-v/yhi)*ph; }
  var svg=sv('svg',{viewBox:'0 0 '+W+' '+H, width:W, height:H, role:'img'}); svg.setAttribute('aria-label', spec.title);
  yt.forEach(function(v){ svg.appendChild(sv('line',{x1:m.l,x2:W-m.r,y1:Y(v),y2:Y(v),'class':v===0?'axis':'grid'})); var tx=sv('text',{x:m.l-6,y:Y(v)+4,'class':'tick','text-anchor':'end'}); tx.textContent=bytes(v); svg.appendChild(tx); });
  for(var u=0;u<=xmax;u+=xs){ var tx=sv('text',{x:X(u),y:H-6,'class':'tick','text-anchor':'middle'}); tx.textContent=u===0? 'start' : durTick(u); svg.appendChild(tx); }
  function draw(l, color, width, opacity){
    var d=l.pts.map(function(q,k){ return (k?'L':'M')+X(q[0]).toFixed(1)+' '+Y(q[1]).toFixed(1); }).join('');
    var path=sv('path',{d:d,'class':'line pick'}); path.style.stroke=color; path.style.strokeWidth=width; path.style.opacity=opacity; path.style.cursor='pointer';
    var tl=sv('title',{}); tl.textContent='Run started '+tFull(RUNS[l.i].start)+', '+ending(l.i)+' after '+dur(RUNS[l.i].end-RUNS[l.i].start); path.appendChild(tl);
    path.addEventListener('click', function(){ openRun(l.key); }); svg.appendChild(path);
  }
  spec.lines.forEach(function(l){ if(l.i!==NR-1 && RUNS[l.i].ended.cause!=='HEAP_FULL') draw(l,'var(--muted)',1.2,0.55); });
  spec.lines.forEach(function(l){ if(l.i!==NR-1 && RUNS[l.i].ended.cause==='HEAP_FULL') draw(l,'var(--critical)',1.4,0.8); });
  spec.lines.forEach(function(l){ if(l.i===NR-1) draw(l,'var(--s1)',2.4,1); });
  box.appendChild(svg);
};
