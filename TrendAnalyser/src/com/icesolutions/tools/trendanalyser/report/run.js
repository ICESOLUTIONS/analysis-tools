// ---------------------------------------------------------------- one run
// A run's data is parsed only when it is opened.
var cache={};
function runData(i){ if(!cache[i]) cache[i]=JSON.parse(document.getElementById('rd-'+i).textContent); return cache[i]; }
function openRun(key, focus){
  var i=runIdx(key); if(i<0) return;
  currentRun=key; sel.value=key;
  selectView('run');
  drawables=drawables.filter(function(d){ return !runView.contains(d.host); });
  renderRun(i);
  setNav([['r-find','Findings'],['r-mem','Memory & GC'],['r-thr','Threads & CPU'],['r-code','Application code'],['r-details','Details'],['r-files','Files']]);
  try{ history.replaceState(null,'','#run='+encodeURIComponent(key)); }catch(e){}
  var el=focus!=null? document.getElementById('rf-'+focus) : null;
  if(el){ el.scrollIntoView({block:'center'}); el.classList.add('hl'); setTimeout(function(){ el.classList.remove('hl'); }, 2500); }
  else window.scrollTo(0,0);
}
function renderRun(i){
  var r=RUNS[i], R=runData(i), V=runView;
  V.textContent='';
  var banner=h('div','banner run'), bl=h('div');
  bl.appendChild(h('div','scope','Scope: one run'+(i===NR-1?' (the latest)':'')+' · run '+(i+1)+' of '+NR));
  bl.appendChild(h('div','what','Started '+tFull(r.start)+' · ran '+dur(r.end-r.start)+(i===NR-1? ' · the latest run' : ' · ended: '+ending(i))));
  bl.appendChild(h('div','meta',r.samples.toLocaleString('en-US')+' samples every '+dur(R.intervalMs)+' · '+r.files+' file'+(r.files>1?'s':'')+(M(r,'gapBefore')!=null? ' · no samples for '+dur(M(r,'gapBefore'))+' before it started' : '')));
  var J=R.jvm; if(J) bl.appendChild(h('div','meta',[J.pid!=null? 'pid '+J.pid : null, J.vm, J.cores? J.cores+' cores' : null, J.maxHeap? 'heap limit '+bytes(J.maxHeap) : null].filter(Boolean).join(' · ')));
  banner.appendChild(bl);
  var nav=h('div','nav'), pb=h('button',null,'‹ Earlier run'), nb=h('button',null,'Later run ›'), ab=h('button',null,'All runs');
  pb.disabled=i===0; nb.disabled=i===NR-1;
  pb.onclick=function(){ openRun(RUNS[i-1].key); }; nb.onclick=function(){ openRun(RUNS[i+1].key); }; ab.onclick=function(){ showAll(); };
  nav.appendChild(pb); nav.appendChild(nb); nav.appendChild(ab); banner.appendChild(nav); V.appendChild(banner);
  var miss=R.t[0]-r.start;
  if(miss>900000) V.appendChild(h('p','meta','Samples cover '+tFull(R.t[0])+' – '+tFull(r.end)+' only: the first '+dur(miss)+' of the run is not in the files, so the charts begin later.'));

  sec(V,'r-find','Findings in this run','Recurring: also found in the run just before this one. Seen before: in earlier runs, but not the one just before. New: not in any earlier run. Hover a badge for details.');
  var fl=runFindings(r.key);
  if(!fl.length) V.appendChild(h('p','muted','No problems found in this run.'));
  else { var fc=h('div','card focus'); fl.forEach(function(f,j){ var row=problemRow(f, recBadge(f, i, true), false); row.id='rf-'+j; fc.appendChild(row); }); V.appendChild(fc); }
  tiles(V, R.tiles);

  var grp=new ZoomGroup(R.t[0], R.t[R.t.length-1], null);
  function gs(key){ var p=R.points[key]; if(p) return {t:p.t, v:p.v}; return R.series[key]? {v:R.series[key]} : null; }
  sec(V,'r-mem','Memory & GC','Drag across a chart to zoom; all charts of this run follow. Double-click to reset.');
  V.appendChild(zoomBar(grp));
  function charts(layout, block){
    var before=V.querySelectorAll('.chart').length;
    layoutCharts(V, layout, gs, R.t, grp);
    if(V.querySelectorAll('.chart').length===before) V.appendChild(h('p','muted','No data for these charts in this run’s files: the trend writer left out '+block+'.'));
  }
  charts(D.layout.memory, '<memory>');
  sec(V,'r-thr','Threads & CPU');
  charts(D.layout.threads, '<threads> and <server>');

  sec(V,'r-code','Application code ('+D.appPackage+'*)','Where threads running '+D.appPackage+'* code spend their time, by call path: endpoint or thread group, then the application methods from caller to callee, then the library or JDK code they were in. Total = share of the selected measure in this branch, self = in the method itself. The busiest branches are open; methods that only pass the call on are shown as one row (A › B › C). Samples are minutes apart, so everything here counts what threads were doing at the moment of each sample, never how long it lasted. CPU is estimated: a thread’s CPU since the previous sample is credited to where it was at the sample, which evens out over many samples.');
  var MT=R.methods, rows=MT.rows.map(function(x){ return [x[0], x[1]/Math.max(1,MT.total), x[2]/Math.max(1,MT.total), x[3], x[3]/Math.max(1,MT.totalCpu), x[5], x[6], x[7], x[8]]; });
  codeFolds(V, R.flame, {title:'Application methods', note:'Working = share of working application thread samples (RUNNABLE, BLOCKED or waiting for a held lock) with the method on the stack; self = it is the deepest application method; waiting = samples parked or waiting in it. Over time = working share per time slice; change compares the first and last fifth after warm-up. Click a row to find it in the call tree.',
    cols:[{name:'Method',fmt:'code'},{name:'Working',fmt:'share'},{name:'Self',fmt:'share'},{name:'CPU incl. (est.)',fmt:'ms'},{name:'CPU share (est.)',fmt:'share'},{name:'Waiting',fmt:'int'},{name:'Over time',fmt:'spark'},{name:'Change',fmt:'pp'},{name:'CPU change',fmt:'pp'}], rows:rows}, MT.marks);
  sec(V,'r-details','Details');
  tablesGrid(V, R.tables);
  sec(V,'r-files','Files','The files this run was built from, in the order they were read (by the time of their first snapshot).');
  var ff=h('div','folds'); V.appendChild(ff);
  fold(ff, 'Files', fv('int',R.fileTable.rows.length)+' file'+(R.fileTable.rows.length===1?'':'s'), null, function(body){ body.appendChild(table(R.fileTable, {noTitle:true})); });
}

