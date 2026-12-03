// ---------------------------------------------------------------- runs and findings
// Page-wide data: the runs, their findings and metrics, and whether a problem recurs across runs.
var RUNS=D.runs, NR=RUNS.length, LAST=RUNS[NR-1];
var METRIC={}; D.metrics.forEach(function(m){ METRIC[m.id]=m; });
/** A run's metric value (null when the run has none). */
function M(r, id){ var v=r.m? r.m[id] : null; return v==null? null : v; }

var byRun={}; D.findings.forEach(function(f){ var r=byRun[f.runKey]=byRun[f.runKey]||{CRITICAL:0,WARNING:0,INFO:0,list:[]}; r[f.sev]++; r.list.push(f); });
function runFindings(key){ return (byRun[key]||{list:[]}).list.slice().sort(function(a,b){ return SEVR[a.sev]-SEVR[b.sev]; }); }
function runIdx(key){ for(var i=0;i<NR;i++) if(RUNS[i].key===key) return i; return -1; }

// How each run ended, decided in Java (RunEnd); the latest has not ended as far as the files tell.
function ending(i){ return RUNS[i].ended.label; }

// Events (restarts, outages, damaged files) are shown, but do not recur and are never "fixed".
var EVENT={}; Object.keys(D.kinds).forEach(function(k){ if(D.kinds[k].event) EVENT[k]=1; });
function kindLabel(kind){ return D.kinds[kind]? D.kinds[kind].label : kind; }

// ---------------------------------------------------------------- recurrence
// A problem is "the same" in two runs when kind and subject (method, lock, endpoint, pool) match.
function fkey(f){ return f.kind+'|'+(f.subject||''); }
var seenBy={}; // fkey -> {runs: {index:1}, list:[findings]}
D.findings.forEach(function(f){ var k=fkey(f), e=seenBy[k]=seenBy[k]||{runs:{},list:[]}; e.runs[runIdx(f.runKey)]=1; e.list.push(f); });
function runsWith(f){ var e=seenBy[fkey(f)]; return e? Object.keys(e.runs).map(Number).sort(function(a,b){ return a-b; }) : []; }
// Recurring: also found in the run just before (streak = how many runs in a row before this one).
// Seen before: found in earlier runs, but not in the one just before. New: not found in any earlier run.
function recurrence(f, idx){
  var all=runsWith(f), before=all.filter(function(k){ return k<idx; }), after=all.filter(function(k){ return k>idx; }), streak=0;
  for(var k=idx-1; k>=0 && all.indexOf(k)>=0; k--) streak++;
  return {before:before, after:after, streak:streak};
}
function nRuns(n){ return n+' run'+(n===1?'':'s'); }
var REC_TIP='Recurring: also found in the run just before this one (and how many runs in a row). Seen before: found in earlier runs, but not in the one just before. New: not found in any earlier run. A problem is the same when kind and subject match (method, lock, endpoint or pool; for heap, GC and thread problems the kind alone).';
function recBadge(f, idx, showLater){
  if(EVENT[f.kind] || NR<2) return null;
  if(f.acrossRuns) return h('span','rec recurring', f.since? 'Since the run of '+tDay(RUNS[Math.max(0,runIdx(f.since))].start) : 'Across runs');
  if(idx===0) return null;   // nothing earlier to compare with
  var r=recurrence(f, idx), txt, cls='rec';
  if(r.streak>0){
    cls+=' recurring';
    txt= r.streak===idx && idx>1? 'Recurring · in every earlier run' : 'Recurring · also in the previous '+(r.streak===1? 'run' : r.streak+' runs');
    if(r.before.length>r.streak) txt+=' ('+r.before.length+' earlier in all)';
  } else if(r.before.length){
    cls+=' seen'; var p=r.before[r.before.length-1];
    txt='Seen before · '+nRuns(r.before.length)+', most recently the run of '+tDay(RUNS[p].start)+' ('+(idx-p)+' runs back)';
  } else txt='New';
  if(showLater && r.after.length) txt+=' · later in '+nRuns(r.after.length);
  var b=h('span',cls,txt); b.title=REC_TIP; return b;
}
/** For sorting: longer streaks first, then more earlier runs. */
function recOrder(f, idx){ var r=recurrence(f, idx); return r.streak*1000+r.before.length; }

// ---------------------------------------------------------------- showing a finding
function runLinkBtn(key, text){ var b=h('button','runlink',text||('run '+RUNS[runIdx(key)].label)); b.onclick=function(e){ e.preventDefault(); e.stopPropagation(); openRun(key); }; return b; }
function factsEl(f){
  if(!f.facts || !f.facts.length) return null;
  var dl=h('dl','facts');
  f.facts.forEach(function(x){ dl.appendChild(h('dt',null,x[0])); dl.appendChild(h('dd',x[2]==='code'?'code':null,x[1])); });
  return dl;
}
/** "Next: ..." — what to do about a finding, when the check says so. */
function nextEl(f, cls){ if(!f.action) return null; var n=h('div',cls||'next'); n.appendChild(h('b',null,'Next: ')); n.appendChild(document.createTextNode(f.action)); return n; }
function findingBody(parent, f){ var fe=factsEl(f); if(fe) parent.appendChild(fe); if(f.detail) parent.appendChild(h('div','d',f.detail)); var ne=nextEl(f); if(ne) parent.appendChild(ne); }
function problemRow(f, badge, withRun){
  var d=h('div','prob'); d.appendChild(sevBadge(f.sev));
  var t=h('div'), tl=h('div','pt'); tl.appendChild(h('b',null,f.title)); if(badge) tl.appendChild(badge); if(withRun) tl.appendChild(runLinkBtn(f.runKey));
  t.appendChild(tl); findingBody(t, f); d.appendChild(t); return d;
}
