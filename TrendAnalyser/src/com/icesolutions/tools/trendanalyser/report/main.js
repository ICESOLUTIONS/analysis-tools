// ---------------------------------------------------------------- the frame: sticky bar and three views
// Runs last: builds the frame and opens the summary (or the view in the URL).
var app=document.getElementById('app');
var top=h('div','top'); document.body.insertBefore(top, app);
var topIn=h('div','top-in'); top.appendChild(topIn);
topIn.appendChild(h('span','brand','Trend analysis'));
var tabs=h('div','tabs'); topIn.appendChild(tabs);
var tabSum=h('button',null,'Summary'), tabAll=h('button',null,'All runs ('+NR+')'), tabRun=h('button',null,'One run:');
var sel=h('select'); RUNS.slice().reverse().forEach(function(r){ var o=h('option',null,tFull(r.start)+(r===LAST?'  (latest)':'')+' · '+dur(r.end-r.start)); o.value=r.key; sel.appendChild(o); });
tabs.appendChild(tabSum); tabs.appendChild(tabAll); tabs.appendChild(tabRun); tabs.appendChild(sel);
tabSum.onclick=function(){ showSummary(); }; tabAll.onclick=function(){ showAll(); };
tabRun.onclick=function(){ openRun(sel.value); }; sel.onchange=function(){ openRun(sel.value); };
var secnav=h('nav','secnav'); top.appendChild(secnav);
function setNav(items){ secnav.textContent=''; items.forEach(function(x){ if(!document.getElementById(x[0])) return; var a=h('a',null,x[1]); a.href='#'+x[0]; a.onclick=function(e){ e.preventDefault(); var t=document.getElementById(x[0]); if(t) t.scrollIntoView({behavior:'smooth',block:'start'}); }; secnav.appendChild(a); }); }
var summaryView=h('div'), allView=h('div'), runView=h('div');
app.appendChild(summaryView); app.appendChild(allView); app.appendChild(runView);
var builtSummary=false, builtAll=false;
function sec(parent, id, title, note){ var t=h('h2',null,title); t.id=id; parent.appendChild(t); if(note) parent.appendChild(h('p','sec-note',note)); }
function redrawVisible(){ drawables.forEach(function(d){ if(d.host.offsetParent) d.draw(); }); }

/** Shows one view ('summary', 'all' or 'run') and marks its tab. */
function selectView(name){
  [[summaryView,tabSum,'summary'],[allView,tabAll,'all'],[runView,tabRun,'run']].forEach(function(v){
    v[0].hidden=v[2]!==name; v[1].setAttribute('aria-selected', v[2]===name);
  });
}
function showSummary(){
  selectView('summary');
  if(!builtSummary){ builtSummary=true; buildSummary(summaryView); } else redrawVisible();
  setNav([['s-verdict','Verdict'],['s-now','What to fix'],['s-health','In numbers'],['s-stab','Stability'],['s-earlier','Not found any more'],['s-runs','Run by run']]);
  try{ history.replaceState(null,'','#summary'); }catch(e){}
  window.scrollTo(0,0);
}
function showAll(scrollTo){
  selectView('all');
  if(!builtAll){ builtAll=true; buildAll(); } else redrawVisible();
  setNav([['a-latest','Latest run'],['a-glance','At a glance'],['a-findings','All findings'],['a-byrun','Run by run'],['a-mem','Memory & GC'],['a-thr','Threads & CPU'],['a-code','Application code'],['a-details','Details'],['a-runs','Runs']]);
  try{ history.replaceState(null,'','#all'); }catch(e){}
  if(scrollTo){ var t=document.getElementById(scrollTo); if(t) t.scrollIntoView(); } else window.scrollTo(0,0);
}

// ---------------------------------------------------------------- start
var h0=location.hash;
if(h0.indexOf('#run=')===0 && runIdx(decodeURIComponent(h0.slice(5)))>=0) openRun(decodeURIComponent(h0.slice(5)));
else if(h0==='#all') showAll();
else showSummary();
