// ---------------------------------------------------------------- executive summary (TL;DR)
// One screen: the verdict; one row per open problem, with a sparkline of the trend behind it (open a row for the facts
// and the full chart); the latest run in numbers; how the runs ended; earlier problems that are not settled yet; and
// run by run, problems and where the CPU goes. Prints on its own (Print / save as PDF).
//
// What is open, what comes first and every sentence about it is decided in Java (summary/Problems, summary/Summary) and
// comes in D.summary; this file only shows it. Findings are referred to by their position in D.findings.

/** Series definitions by key, from the chart layout (name, colour slot, dashed). */
var LAYOUT_SERIES={};
['memory','threads'].forEach(function(s){ (D.layout[s]||[]).forEach(function(c){ c.series.forEach(function(x){ if(!LAYOUT_SERIES[x.key]) LAYOUT_SERIES[x.key]=x; }); }); });

function copyText(text, btn){
  function done(){ var t=btn.textContent; btn.textContent='Copied'; setTimeout(function(){ btn.textContent=t; },1500); }
  function fallback(){ var ta=h('textarea'); ta.value=text; ta.style.position='fixed'; ta.style.opacity='0'; document.body.appendChild(ta); ta.select(); try{ document.execCommand('copy'); done(); }catch(e){} ta.remove(); }
  if(navigator.clipboard && navigator.clipboard.writeText) navigator.clipboard.writeText(text).then(done, fallback); else fallback();
}

/** The latest run's key numbers, each against the median of the earlier runs: an overview also when nothing is wrong. */
var HEALTH=['reqRate','reqMean','err5xx','cpuPerReq','procCpu','gcAvg','liveEnd','peakThreads'];
function median(a){ a=a.slice().sort(function(x,y){ return x-y; }); return a[Math.floor(a.length/2)]; }
/** True when a run covers (nearly) a whole day, so what follows the traffic can be compared. */
function wholeDay(r){ return r.end-(r.firstTs||r.start) >= 20*3600000; }
function healthTiles(V){
  var list=[], compared=false, before=RUNS.slice(0,NR-1);
  var young=before.length>0 && LAST.end-LAST.start < 0.5*median(before.map(function(r){ return r.end-r.start; }));
  HEALTH.forEach(function(id){
    var v=M(LAST,id), m=METRIC[id]; if(v==null || !m) return;
    var pool=m.byLoad && wholeDay(LAST)? before.filter(wholeDay) : before, sub=null;
    var old=pool.map(function(r){ return M(r,id); }).filter(function(y){ return y!=null; });
    if(young && m.growsWithUptime) sub='too early to compare';
    else if(old.length>=3){
      var usual=median(old), was=fv(m.unit,usual), matters=Math.abs(v-usual)>=(m.notable||0), ratio=matters && usual>0? v/usual : 1; compared=true;
      if(m.byLoad && !wholeDay(LAST)) sub='usually '+was+' (other hours)';
      else sub= ratio>=20? '▲ far above the usual '+was : ratio>=1.5? '▲ '+ratio.toFixed(1)+'× the usual '+was : ratio<=0.67? '▼ '+ratio.toFixed(1)+'× the usual '+was : 'usually '+was;
    }
    var now=m.lastHour? M(LAST,m.lastHour) : null;
    if(now!=null && Math.abs(now-v)>=(m.notable||0)) sub=(sub? sub+' · ' : '')+'last hour '+fv(m.unit,now);
    list.push({label:m.title, value:v, fmt:m.unit, sub:sub});
  });
  if(!list.length) return;
  sec(V,'s-health','The latest run in numbers', compared? 'Averages over the run, each against the median of the earlier runs; ▲ and ▼ mark a difference of half or more that is large enough to matter. What follows the traffic is only compared between runs that cover a whole day.' : null);
  tiles(V,list);
}

/** Median uptime of the last third of the runs compared with the first third; null with fewer than 6 runs. */
function uptimeChange(){
  if(NR<6) return null;
  var third=Math.max(1,Math.floor(NR/3));
  var a=median(RUNS.slice(0,third).map(function(r){ return r.end-r.start; })), b=median(RUNS.slice(NR-third).map(function(r){ return r.end-r.start; }));
  var ch=a? (b-a)/a*100 : 0;
  return Math.abs(ch)<15? 'about the same as in the first runs' : Math.round(Math.abs(ch))+' % '+(ch<0?'shorter':'longer')+' than in the first runs';
}

function openFinding(f){ openRun(f.runKey, runFindings(f.runKey).indexOf(f)); }

function buildSummary(V){
  var S=D.summary;

  // ---- verdict
  var banner=h('div','banner exec'); banner.id='s-verdict';
  var bl=h('div'); bl.appendChild(h('div','scope','Executive summary · '+nRuns(NR)+' · '+tFull(D.from)+' – '+tFull(D.to)));
  var head=h('h1','verdict sev '+S.colour); head.appendChild(h('i')); head.appendChild(document.createTextNode(S.state)); bl.appendChild(head);
  bl.appendChild(h('p','lead',S.lead+(S.deadline && Date.now()>S.deadline? ' (The projected time has passed.)' : '')));
  if(S.first){ var fp=h('p','lead'); fp.appendChild(h('b',null,'First: ')); fp.appendChild(document.createTextNode(S.first)); bl.appendChild(fp); }
  bl.appendChild(h('p','basis',S.basis));
  banner.appendChild(bl);
  var btns=h('div','exec-btns no-print');
  var cb=h('button','btn','Copy as text'); cb.onclick=function(){ copyText(S.text, cb); }; btns.appendChild(cb);
  var pb=h('button','btn','Print / save as PDF'); pb.onclick=function(){ window.print(); }; btns.appendChild(pb);
  banner.appendChild(btns);
  V.appendChild(banner);

  // ---- open problems: one row each, with what to do next
  if(S.open.length){
    sec(V,'s-now','What to fix','Open problems, most urgent first. Click a row for the facts and the full chart.');
    var list=h('div','tl-list'); V.appendChild(list);
    S.open.forEach(function(p,i){ summaryRow(list, p, i===0); });
  }
  if(S.watch.length){
    var w=h('p','tl-note'); w.appendChild(h('b',null,'Watch: '));
    S.watch.forEach(function(i,k){ var f=D.findings[i]; if(k) w.appendChild(document.createTextNode(' · ')); var b=h('button','runlink',f.title); b.onclick=function(){ openFinding(f); }; w.appendChild(b); });
    V.appendChild(w);
  }
  healthTiles(V);

  // ---- how the runs ended
  if(NR>1){
    sec(V,'s-stab','Stability over '+nRuns(NR));
    var st=h('div','tl-stats'); V.appendChild(st);
    stat(st, String(S.restarts), 'restart'+(S.restarts===1?'':'s'), S.ends);
    stat(st, dur(median(RUNS.map(function(r){ return r.end-r.start; }))), 'median uptime', uptimeChange());
    stat(st, dur(S.sampledMs), 'of '+dur(S.spanMs)+' in the files', 'the rest is time without samples, not proven downtime');
    if(S.planned) V.appendChild(h('p','tl-note',S.planned.count+' of the '+S.restarts+' runs ended between '+S.planned.from+' and '+S.planned.to+' ('+D.zone+').'));
    var sm=h('div','chart'); V.appendChild(sm); new RunStrip(sm, {title:'Runs'});
  }

  // ---- earlier problems that are not settled, and how many are
  if(S.earlier.length || S.gone){
    sec(V,'s-earlier','Not found any more', S.earlier.length? 'Not in the last run or two that could have shown them. A problem is settled when it has been away longer than ever before, and for at least three such runs.' : null);
    var el=h('div','tl-earlier'); V.appendChild(el);
    S.earlier.forEach(function(p){
      var f=D.findings[p.finding], b=h('button','tl-chip'); b.appendChild(sevBadge(p.sev));
      var t=h('span','t',f.title); b.title=f.title; b.appendChild(t);
      b.appendChild(h('span','m',p.about.join(', ')));
      b.onclick=function(){ openFinding(f); };
      el.appendChild(b);
    });
    if(S.gone){ var more=h('button','runlink',S.gone+' earlier problem'+(S.gone>1?'s':'')+' not seen since, in “All runs” ›'); more.onclick=function(){ showAll('a-findings'); }; el.appendChild(more); }
  }

  // ---- run by run
  if(NR>1){
    sec(V,'s-runs','Run by run','Each bar is one run, oldest first. Click a bar to open the run.');
    var g2=h('div','charts'); V.appendChild(g2);
    var c1=h('div','chart'); g2.appendChild(c1);
    new StackedRuns(c1, {title:'Findings per run', unit:'int', runs:RUNS.map(function(r){ return r.key; }), series:[
      {name:'Critical', color:'var(--critical)', values:RUNS.map(function(r){ return runProblems(r.key).CRITICAL; })},
      {name:'Warnings', color:'var(--warning)', values:RUNS.map(function(r){ return runProblems(r.key).WARNING; })}]});
    var W=D.global.workload;
    if(W && W.series.length){
      var c2=h('div','chart'); g2.appendChild(c2);
      new StackedRuns(c2, {title:'Where the application’s CPU goes (share per run, est.)', unit:'pct', percent:true, runs:W.runs,
        series:W.series.map(function(s,i){ return {name:s.name, values:s.values, color: s.name==='Other'? 'var(--other)' : 'var(--s'+(i+1)+')'}; })});
    }
  }
}

function stat(parent, value, label, sub){
  var s=h('div','tl-stat'), top=h('div'); top.appendChild(h('b',null,value)); top.appendChild(h('span','l',' '+label)); s.appendChild(top);
  if(sub) s.appendChild(h('div','s',sub));
  parent.appendChild(s);
}

/**
 * A row: severity, the problem, what it leads to, what to do next, what it costs and its history, and a sparkline.
 * Click to open the facts and the full chart (drawn on first open, when it has a width).
 */
function summaryRow(list, p, isFirst){
  var f=D.findings[p.finding], ri=runIdx(f.runKey), row=h('div','tl-row');
  var head=h('button','tl-head'); head.setAttribute('aria-expanded','false');
  head.appendChild(sevBadge(p.sev));
  var t=h('span','tl-title'); t.appendChild(h('b',null,f.title));
  if(p.effects.length) t.appendChild(h('span','tl-leads','Leads to: '+p.effects.map(function(e){ return D.findings[e.finding].title; }).join(' · ')));
  if(p.next && !isFirst){ var nx=h('span','tl-next'); nx.appendChild(h('b',null,'Next: ')); nx.appendChild(document.createTextNode(p.next)); t.appendChild(nx); }
  if(p.about.length) t.appendChild(h('span','tl-meta'+(p.worse? ' worse' : ''),p.about.join(' · ')));
  head.appendChild(t);
  var sp=h('span','tl-spark'); head.appendChild(sp); sparkline(sp, f, ri);
  head.appendChild(h('span','tl-chev'));
  var body=h('div','tl-body'); body.hidden=true;
  row.appendChild(head); row.appendChild(body); list.appendChild(row);
  var filled=false;
  head.onclick=function(){
    var open=body.hidden; body.hidden=!open; head.setAttribute('aria-expanded', String(open)); row.classList.toggle('open', open);
    if(open && !filled){ filled=true; rowBody(body, p, f, ri); }
  };
}

function rowBody(body, p, f, ri){
  if(f.detail) body.appendChild(h('p','d',f.detail));
  var fe=factsEl(f); if(fe) body.appendChild(fe);
  var ne=nextEl({action:p.next}); if(ne) body.appendChild(ne);
  p.effects.forEach(function(e){
    var a=D.findings[e.finding], ah=h('div','tl-also-head'); ah.appendChild(sevBadge(e.sev)); ah.appendChild(h('b',null,a.title)); body.appendChild(ah);
    if(e.evidence) body.appendChild(h('p','d','Why it belongs here: '+e.evidence+'.'));
    var ae=factsEl(a); if(ae) body.appendChild(ae);
    var an=nextEl(a); if(an) body.appendChild(an);
  });
  var ch=h('div','tl-chart'); body.appendChild(ch);
  if(!evidenceChart(ch, f, ri)) ch.remove();
  var foot=h('div','tl-foot');
  var open=h('button','runlink no-print','Open in the run ›'); open.onclick=function(){ openFinding(f); }; foot.appendChild(open);
  body.appendChild(foot);
}

/** The values behind a finding's sparkline: {v, t (null = evenly spaced), unit}, or null. */
function sparkData(f, ri){
  var e=f.evidence; if(!e) return null;
  if(e.type==='series'){
    var R=runData(ri), key=e.spark||e.keys[0], p=R.points[key];
    if(p) return {v:p.v, t:p.t, unit:e.unit};
    return R.series[key]? {v:R.series[key], t:R.t, unit:e.unit} : null;
  }
  if(e.type==='time') return {v:e.values, t:e.t, unit:e.unit};
  if(e.type==='perRun') return {v:e.values, t:null, unit:e.unit};
  if(e.type==='metric') return NR>1? {v:RUNS.map(function(r){ return M(r,e.id); }), t:null, unit:e.unit} : null;
  return null;
}

/** A small zero-based line (highest value per pixel column, so spikes stay visible) and its last value; for "compare", the top pair as two bars. */
function sparkline(host, f, ri){
  var e=f.evidence; if(!e) return;
  host.title=e.title;
  if(e.type==='compare'){
    if(!e.labels.length) return;
    var mx=Math.max(e.a[0], e.b[0], 1), bars=h('span','tl-pair');
    [[e.a[0],'var(--s2)'],[e.b[0],'var(--s1)']].forEach(function(x){ var i=h('i'); i.style.width=(100*x[0]/mx).toFixed(1)+'%'; i.style.background=x[1]; bars.appendChild(i); });
    host.appendChild(bars);
    host.appendChild(h('span','tl-val', fv(e.unit,e.a[0])+' vs '+fv(e.unit,e.b[0])));
    host.title=e.title+': '+e.labels[0]+', '+e.aName.toLowerCase()+' vs '+e.bName.toLowerCase();
    return;
  }
  var d=sparkData(f, ri); if(!d) return;
  var W=120, H=26, n=d.v.length, cols={}, xs=[], last=null, peak=null;
  var t0=d.t? d.t[0] : 0, t1=d.t? d.t[n-1] : n-1;
  for(var i=0;i<n;i++){
    var v=d.v[i]; if(v==null || !isFinite(v)) continue; last=v; if(peak==null || v>peak) peak=v;
    var x=Math.round(((d.t? d.t[i] : i)-t0)/((t1-t0)||1)*(W-6))+3;
    if(cols[x]==null){ cols[x]=v; xs.push(x); } else if(v>cols[x]) cols[x]=v;
  }
  if(!xs.length) return;
  var hi=Math.max.apply(null, xs.map(function(x){ return cols[x]; })), lo=Math.min(0, Math.min.apply(null, xs.map(function(x){ return cols[x]; })));
  function Y(v){ return (H-3-(v-lo)/((hi-lo)||1)*(H-6)).toFixed(1); }
  var svg=sv('svg',{viewBox:'0 0 '+W+' '+H, width:W, height:H, 'aria-hidden':'true'});
  svg.appendChild(sv('line',{x1:0,x2:W,y1:Y(lo),y2:Y(lo),'class':'axis'}));
  svg.appendChild(sv('polyline',{points:xs.map(function(x){ return x+','+Y(cols[x]); }).join(' '),'class':'tl-line'}));
  var lx=xs[xs.length-1]; svg.appendChild(sv('circle',{cx:lx,cy:Y(cols[lx]),r:2.5,'class':'tl-dot'}));
  host.appendChild(svg);
  host.appendChild(h('span','tl-cap', e.type==='perRun' || e.type==='metric'? NR+' runs' : dur((d.t? d.t[n-1]-d.t[0] : 0))));
  var shown=e.sparkValue==='max'? peak : last, txt=d.unit==='bytes'? bytes(shown) : fv(d.unit, shown);
  host.appendChild(h('span','tl-val', e.sparkValue==='max'? 'max '+txt : txt));
}

/** What a chart covers: the run and how long it is. Rows of the summary can come from different runs. */
function runScope(ri){ var r=RUNS[ri]; return (ri===NR-1? 'latest run' : 'run of '+tFull(r.start))+', '+dur(r.end-(r.firstTs||r.start)); }
/** Draws the chart a check attached to a finding; false when there is none or no data for it. */
function evidenceChart(host, f, ri){
  var e=f.evidence; if(!e) return false;
  var title=e.title+' · '+runScope(ri);
  if(e.type==='series'){
    var R=runData(ri), series=[];
    e.keys.forEach(function(key){
      var d=LAYOUT_SERIES[key]||{name:key, slot:1, dash:false}, p=R.points[key], v=R.series[key];
      if(p) series.push({name:d.name, slot:d.slot, dash:d.dash, t:p.t, v:p.v}); else if(v) series.push({name:d.name, slot:d.slot, dash:d.dash, v:v});
    });
    if(!series.length) return false;
    new TimeChart(host, {title:title, unit:e.unit, series:series}, R.t, new ZoomGroup(R.t[0], R.t[R.t.length-1], null));
  } else if(e.type==='time'){
    new TimeChart(host, {title:title, unit:e.unit, series:[{name:e.title, slot:1, v:e.values}]}, e.t, new ZoomGroup(e.t[0], e.t[e.t.length-1], null));
  } else if(e.type==='metric'){
    if(NR<2) return false;
    new RunChart(host, {title:e.title+', per run', unit:e.unit, get:function(r){ return M(r,e.id); }});
  } else if(e.type==='perRun'){
    var byKey={}; e.runs.forEach(function(k,i){ byKey[k]=e.values[i]; });
    new RunChart(host, {title:e.title, unit:e.unit, get:function(r){ return byKey[r.key]; }});
  } else if(e.type==='compare'){
    compareBars(host, e);
  } else return false;
  return true;
}

/** Two bars per label, e.g. share around full GCs vs normally. */
function compareBars(host, e){
  host.appendChild(h('h4',null,e.title));
  var lg=h('div','legend'); [[e.aName,'var(--s2)'],[e.bName,'var(--s1)']].forEach(function(x){ var it=h('span','lg-item'), k=h('span','lg-box'); k.style.setProperty('--c',x[1]); it.appendChild(k); it.appendChild(document.createTextNode(x[0])); lg.appendChild(it); });
  host.appendChild(lg);
  var mx=Math.max.apply(null, e.a.concat(e.b).concat([1])), list=h('div','cmp');
  e.labels.forEach(function(label,i){
    var row=h('div','cmp-row'); row.appendChild(h('div','cmp-label',label));
    [[e.a[i],'var(--s2)'],[e.b[i],'var(--s1)']].forEach(function(x){
      var line=h('div','cmp-line'), bar=h('i'); bar.style.width=(100*x[0]/mx).toFixed(1)+'%'; bar.style.background=x[1];
      line.appendChild(bar); line.appendChild(h('span',null,fv(e.unit,x[0]))); row.appendChild(line);
    });
    list.appendChild(row);
  });
  host.appendChild(list);
}

/** One stacked bar per run; {@code percent} scales to 100 %. Click a bar to open the run. */
function StackedRuns(host, spec){ this.host=host; this.spec=spec; drawables.push(this); this.draw(); }
StackedRuns.prototype.draw=function(){
  var spec=this.spec, host=this.host, n=spec.runs.length; host.textContent='';
  var head=h('div','chart-head'); head.appendChild(h('h4',null,spec.title));
  var lg=h('div','legend'); spec.series.forEach(function(s){ var it=h('span','lg-item'), k=h('span','lg-box'); k.style.setProperty('--c',s.color); it.appendChild(k); it.appendChild(document.createTextNode(s.name)); lg.appendChild(it); });
  head.appendChild(lg); host.appendChild(head);
  var box=h('div','plot'); host.appendChild(box);
  var W=Math.max(280, Math.floor(box.getBoundingClientRect().width)), H=180, m={l:44,r:8,t:8,b:24}, pw=W-m.l-m.r, ph=H-m.t-m.b;
  var sums=[]; for(var i=0;i<n;i++){ var s=0; spec.series.forEach(function(se){ var v=se.values[i]; if(v!=null) s+=v; }); sums.push(s); }
  var top=spec.percent? 100 : Math.max(1, Math.max.apply(null, sums));
  var yt=spec.percent? [0,25,50,75,100] : yTicks(0, top, 'int'); top=yt[yt.length-1];
  function Y(v){ return m.t+(1-v/top)*ph; }
  var svg=sv('svg',{viewBox:'0 0 '+W+' '+H, width:W, height:H, role:'img'}); svg.setAttribute('aria-label', spec.title);
  yt.forEach(function(v){ svg.appendChild(sv('line',{x1:m.l,x2:W-m.r,y1:Y(v),y2:Y(v),'class':v===0?'axis':'grid'})); var tx=sv('text',{x:m.l-6,y:Y(v)+4,'class':'tick','text-anchor':'end'}); tx.textContent=spec.percent? v+' %' : fv('int',v); svg.appendChild(tx); });
  var bw=pw/n, gap=bw>6? 2 : 0, every=Math.max(1,Math.ceil(n/Math.max(2,Math.floor(pw/90))));
  var tip=h('div','tip'); tip.hidden=true;
  spec.runs.forEach(function(key,i){
    var x=m.l+i*bw, y=m.t+ph, r=RUNS[runIdx(key)];
    if(i%every===0 && r){ var tx=sv('text',{x:x+bw/2,y:H-6,'class':'tick','text-anchor':'middle'}); tx.textContent=tDay(r.start); svg.appendChild(tx); }
    spec.series.forEach(function(se){
      var v=se.values[i]; if(v==null || v<=0) return;
      var hgt=v/top*ph; y-=hgt;
      var rc=sv('rect',{x:(x+gap/2).toFixed(1), y:y.toFixed(1), width:Math.max(0.6,bw-gap).toFixed(1), height:Math.max(0.5,hgt-(gap? 1 : 0)).toFixed(1)});
      rc.style.fill=se.color; svg.appendChild(rc);
    });
    var hit=sv('rect',{x:x.toFixed(1), y:m.t, width:Math.max(1,bw).toFixed(1), height:ph, fill:'transparent', 'class':'pick'});
    hit.addEventListener('pointermove', function(ev){
      tip.textContent=''; tip.appendChild(h('div','tip-time','Run started '+(r? tFull(r.start) : key)));
      spec.series.slice().reverse().forEach(function(se){ var v=se.values[i]; var row=h('div','tip-row'), k=h('span','lg-box'); k.style.setProperty('--c',se.color); row.appendChild(k); row.appendChild(h('b',null,v==null? '–' : spec.percent? fv('pct',v) : fv('int',v))); row.appendChild(h('span','tip-name',se.name)); tip.appendChild(row); });
      tip.hidden=false; var bb=svg.getBoundingClientRect(), px=ev.clientX-bb.left, tw=tip.offsetWidth; tip.style.left=(px+14+tw>bb.width? Math.max(0,px-14-tw) : px+14)+'px';
    });
    hit.addEventListener('pointerleave', function(){ tip.hidden=true; });
    hit.addEventListener('click', function(){ if(r) openRun(r.key); });
    svg.appendChild(hit);
  });
  box.appendChild(svg); box.appendChild(tip);
};
