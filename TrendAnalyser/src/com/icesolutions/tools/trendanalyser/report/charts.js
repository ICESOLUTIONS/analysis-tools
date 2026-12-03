// Time charts (TimeChart, zoomable, min-max bands, shortened gaps) and run-by-run charts (RunChart).
// ---------------------------------------------------------------- axes
function niceStep(raw){ var p=Math.pow(10,Math.floor(Math.log10(raw))), f=raw/p; return (f<=1?1:f<=2?2:f<=2.5?2.5:f<=5?5:10)*p; }
// Steps for a duration axis (ms): the steps a clock has, so ticks read 100 ms, 30s, 15m, 6h, 1d and not 13h 53m.
var DSTEPS=[1,2,5,10,20,50,100,200,500,1e3,2e3,5e3,10e3,15e3,30e3,60e3,120e3,300e3,600e3,900e3,1800e3,3600e3,7200e3,10800e3,21600e3,43200e3,86400e3,172800e3,345600e3,604800e3,1209600e3,2592000e3];
function durStep(raw){ for(var i=0;i<DSTEPS.length;i++) if(DSTEPS[i]>=raw) return DSTEPS[i]; return niceStep(raw/86400e3)*86400e3; }
function yTicks(min, max, unit){
  var sc=1; if(unit==='bytes'||unit==='bps') sc = max>=1073741824? 1073741824 : 1048576;   // whole GB steps from 1 GB, so ticks read 1 GB, 2 GB, not 1000 MB, 1.95 GB
  var step=niceStep((max-min)/sc/4)*sc, out=[];
  if(unit==='dur') step=durStep((max-min)/4);
  if(unit==='int') step=Math.max(1, step%1? Math.ceil(step) : step);   // whole numbers step in whole numbers
  var v=Math.floor(min/step)*step;
  for(var i=0;i<20;i++){ out.push(v); if(v>=max-step*1e-9) break; v+=step; }
  return out;
}
var TSTEPS=[60e3,300e3,900e3,1800e3,3600e3,10800e3,21600e3,43200e3,86400e3,172800e3,604800e3,1209600e3,2592000e3];
function tTicks(t0, t1, maxN){
  var step=TSTEPS[TSTEPS.length-1];
  for(var i=0;i<TSTEPS.length;i++) if((t1-t0)/TSTEPS[i]<=maxN){ step=TSTEPS[i]; break; }
  var off=new Date(t0).getTimezoneOffset()*60000, out=[];
  for(var t=Math.ceil((t0-off)/step)*step+off; t<=t1; t+=step) out.push(t);
  return {ticks:out, step:step};
}
function lowerBound(a, x){ var lo=0, hi=a.length; while(lo<hi){ var m=(lo+hi)>>1; if(a[m]<x) lo=m+1; else hi=m; } return lo; }
function nearestIdx(T, t){ var i=lowerBound(T,t); if(i<=0) return 0; if(i>=T.length) return T.length-1; return (t-T[i-1] <= T[i]-t)? i-1 : i; }
function legendKey(se, box){ var k=h('span',(box?'lg-box':'lg-key')+(se.dash?' dash':'')); k.style.setProperty('--c','var(--s'+se.slot+')'); return k; }

// Time scale that squeezes long gaps between segments (runs) to a short break.
function timeScale(t0, t1, segs){
  var lin={v:function(t){ return t-t0; }, inv:function(o){ return t0+o; }, total:Math.max(1,t1-t0), segs:[[t0,t1]], gaps:[]};
  if(!segs || segs.length<2) return lin;
  var s=[]; segs.forEach(function(x){ var a=Math.max(x[0],t0), b=Math.min(Math.max(x[1],x[0]+60000),t1); if(b>a) s.push([a,b]); });
  if(s.length<2) return lin;
  s.sort(function(a,b){ return a[0]-b[0]; });
  var merged=[]; s.forEach(function(x){ var l=merged[merged.length-1]; if(l && x[0]<=l[1]) l[1]=Math.max(l[1],x[1]); else merged.push([x[0],x[1]]); });
  var active=merged.reduce(function(a,x){ return a+x[1]-x[0]; },0), gapW=Math.max(active*0.015,60000), maxGap=Math.max(3600e3, active*0.03);
  var offs=[], ws=[], acc=0, gaps=[];
  merged.forEach(function(x,i){
    if(i>0){ var g=x[0]-merged[i-1][1]; var w=g>maxGap? gapW : g; if(g>maxGap) gaps.push({at:acc+w/2, real:g}); ws.push(w); acc+=w; }
    offs.push(acc); acc+=x[1]-x[0];
  });
  return {
    v:function(t){ for(var i=merged.length-1;i>=0;i--){ if(t>=merged[i][0]) return offs[i]+Math.min(t-merged[i][0], merged[i][1]-merged[i][0]); } return 0; },
    inv:function(o){ for(var i=merged.length-1;i>=0;i--){ if(o>=offs[i]) return merged[i][0]+Math.min(o-offs[i], merged[i][1]-merged[i][0]); } return merged[0][0]; },
    total:Math.max(1,acc), segs:merged, gaps:gaps
  };
}

// ---------------------------------------------------------------- zoomable time chart
function ZoomGroup(t0, t1, segments){ this.full=[t0,t1]; this.range=null; this.charts=[]; this.segments=segments; this.listeners=[]; }
ZoomGroup.prototype.cur=function(){ return this.range||this.full; };
ZoomGroup.prototype.set=function(r){
  if(r){ r=[Math.max(r[0],this.full[0]), Math.min(r[1],this.full[1])]; if(r[1]-r[0]<5*60000) return; if(r[0]<=this.full[0] && r[1]>=this.full[1]) r=null; }
  this.range=r; this.charts.forEach(function(c){ c.draw(); }); this.listeners.forEach(function(f){ f(); });
};
function zoomBar(group){
  var bar=h('div','chips'), span=group.full[1]-group.full[0];
  var presets=[['All',0],['30 days',30*86400e3],['7 days',7*86400e3],['24 h',86400e3],['6 h',6*3600e3],['1 h',3600e3]].filter(function(p){ return p[1]===0 || p[1]<span*0.8; });
  var btns=presets.map(function(p){
    var b=h('button',null,p[0]);
    b.onclick=function(){ group.set(p[1]? [group.full[1]-p[1], group.full[1]] : null); };
    bar.appendChild(b); return {b:b,p:p};
  });
  var lab=h('span','hint'); bar.appendChild(lab);
  function upd(){ var r=group.range; btns.forEach(function(x){ x.b.setAttribute('aria-pressed', r? (x.p[1] && Math.abs((r[1]-r[0])-x.p[1])<60000 && r[1]===group.full[1]) : x.p[1]===0); });
    lab.textContent = r? 'Showing '+tFull(r[0])+' – '+tFull(r[1])+'. Double-click a chart to reset.' : 'Drag across a chart to zoom in; all charts below follow.'; }
  group.listeners.push(upd); upd();
  return bar;
}
function TimeChart(host, spec, baseT, group, markers){
  this.host=host; this.spec=spec; this.baseT=baseT; this.group=group; this.markers=markers||[];
  group.charts.push(this); drawables.push(this); this.draw();
}
TimeChart.prototype.draw=function(){
  var self=this, spec=this.spec, host=this.host, g=this.group, baseT=this.baseT;
  host.textContent='';
  var head=h('div','chart-head'); head.appendChild(h('h4',null,spec.title));
  if(spec.series.length>1){ var lg=h('div','legend'); spec.series.forEach(function(se){ var it=h('span','lg-item'); it.appendChild(legendKey(se)); it.appendChild(document.createTextNode(se.name)); lg.appendChild(it); }); head.appendChild(lg); }
  host.appendChild(head);
  var box=h('div','plot'); host.appendChild(box);
  var W=Math.max(280, Math.floor(box.getBoundingClientRect().width)), H=200, m={l:64,r:12,t:10,b:24}, pw=W-m.l-m.r, ph=H-m.t-m.b;
  var r=g.cur(), t0=r[0], t1=r[1], sc=timeScale(t0,t1,g.segments);
  function X(t){ return m.l+sc.v(t)/sc.total*pw; }
  var vis=spec.series.map(function(se){ var T=se.t||baseT; return {se:se, T:T, a:Math.max(0,lowerBound(T,t0)-1), b:Math.min(T.length,lowerBound(T,t1)+1)}; });
  var v0=0, v1=-Infinity;
  vis.forEach(function(s){ var se=s.se; for(var i=s.a;i<s.b;i++){ var hi=se.hi? se.hi[i] : se.v[i], lo=se.lo? se.lo[i] : se.v[i]; if(hi!=null && hi>v1) v1=hi; if(lo!=null && lo<v0) v0=lo; } });
  if(!isFinite(v1)){ box.appendChild(h('p','muted','No data in this range')); return; }
  if(v1<=v0) v1=v0+1;
  var yt=yTicks(v0,v1,spec.unit), ylo=yt[0], yhi=yt[yt.length-1];
  function Y(v){ return m.t+(1-(v-ylo)/(yhi-ylo))*ph; }
  var svg=sv('svg',{viewBox:'0 0 '+W+' '+H, width:W, height:H, role:'img'}); svg.setAttribute('aria-label', spec.title);
  var ystep=yt.length>1? yt[1]-yt[0] : 1, dec=Math.min(3,Math.max(0,-Math.floor(Math.log10(ystep)+1e-9)));
  yt.forEach(function(v){
    svg.appendChild(sv('line',{x1:m.l,x2:W-m.r,y1:Y(v),y2:Y(v),'class':v===ylo?'axis':'grid'}));
    var tx=sv('text',{x:m.l-6,y:Y(v)+4,'class':'tick','text-anchor':'end'});
    tx.textContent= spec.unit==='bytes'? bytes(v) : spec.unit==='bps'? bytes(v)+'/s' : spec.unit==='dur'? durTick(v) : v.toFixed(dec)+(spec.unit==='pct'?' %' : spec.unit==='ms'? ' ms' : ''); svg.appendChild(tx);
  });
  var clipId='c'+(++clipSeq), cp=sv('clipPath',{id:clipId}); cp.appendChild(sv('rect',{x:m.l,y:0,width:pw,height:H-m.b+1})); svg.appendChild(cp);
  var plotG=sv('g',{'clip-path':'url(#'+clipId+')'});
  var lastX=-1e9;
  sc.segs.forEach(function(sg){
    var segPx=X(sg[1])-X(sg[0]);
    if(segPx<110){ var xs=X(sg[0]); if(xs-lastX>=70){ lastX=xs; var t0x=sv('text',{x:xs,y:H-6,'class':'tick','text-anchor':'start'}); t0x.textContent=tDay(sg[0]); svg.appendChild(t0x); } return; }
    var tt=tTicks(sg[0],sg[1],Math.max(1,Math.floor(segPx/110))), multiDay=(sg[1]-sg[0])>86400e3;
    tt.ticks.forEach(function(t){
      var x=X(t); if(x-lastX<70) return; lastX=x;
      var d=new Date(t), lab = tt.step>=86400e3? tDay(t) : (multiDay && d.getHours()===0 && d.getMinutes()===0)? tDay(t) : tHM(t);
      var tx=sv('text',{x:x,y:H-6,'class':'tick','text-anchor':'middle'}); tx.textContent=lab; svg.appendChild(tx);
    });
  });
  sc.gaps.forEach(function(gp){
    var x=m.l+gp.at/sc.total*pw, y=H-m.b;
    var br=sv('path',{d:'M'+(x-5)+' '+(y+5)+'L'+(x-1)+' '+(y-5)+'M'+(x+1)+' '+(y+5)+'L'+(x+5)+' '+(y-5),'class':'axis'});
    var tl=sv('title',{}); tl.textContent='No samples for '+dur(gp.real)+' (gap shortened)'; br.appendChild(tl); svg.appendChild(br);
  });
  var mk=this.markers.filter(function(x){ return x.t>t0 && x.t<t1; });
  if(mk.length<=30) mk.forEach(function(x){ var ln=sv('line',{x1:X(x.t),x2:X(x.t),y1:m.t,y2:H-m.b,'class':'marker'}); var tl=sv('title',{}); tl.textContent=x.label; ln.appendChild(tl); svg.appendChild(ln); });

  vis.forEach(function(s){
    var se=s.se, T=s.T, n=s.b-s.a, col='var(--s'+se.slot+')', d='', pen=false, bands=[], top=[], bot=[];
    function flush(){ if(top.length>1) bands.push(top.concat(bot.reverse())); top=[]; bot=[]; }
    if(n > pw*1.2){
      var C=Math.ceil(pw)+1, sum=new Float64Array(C), cnt=new Uint32Array(C), mn=new Float64Array(C).fill(Infinity), mx=new Float64Array(C).fill(-Infinity), gap=new Uint8Array(C);
      for(var i=s.a;i<s.b;i++){
        var x=Math.floor(X(T[i])-m.l); if(x<0||x>=C) continue;
        var v=se.v[i]; if(v==null){ gap[x]=1; continue; }
        var lo=se.lo? se.lo[i] : v, hi=se.hi? se.hi[i] : v;
        sum[x]+=v; cnt[x]++; if(lo<mn[x]) mn[x]=lo; if(hi>mx[x]) mx[x]=hi;
      }
      for(var x2=0;x2<C;x2++){
        if(gap[x2] && !cnt[x2]){ pen=false; flush(); continue; }
        if(!cnt[x2]) continue;
        var px=m.l+x2+0.5;
        d+=(pen?'L':'M')+px.toFixed(1)+' '+Y(sum[x2]/cnt[x2]).toFixed(1); pen=true;
        top.push(px.toFixed(1)+','+Y(mx[x2]).toFixed(1)); bot.push(px.toFixed(1)+','+Y(mn[x2]).toFixed(1));
        if(gap[x2]){ pen=false; flush(); }
      }
      flush();
    } else {
      for(var j=s.a;j<s.b;j++){
        var vv=se.v[j]; if(vv==null){ pen=false; flush(); continue; }
        var xx=X(T[j]);
        d+=(pen?'L':'M')+xx.toFixed(1)+' '+Y(vv).toFixed(1); pen=true;
        if(se.lo){ top.push(xx.toFixed(1)+','+Y(se.hi[j]).toFixed(1)); bot.push(xx.toFixed(1)+','+Y(se.lo[j]).toFixed(1)); }
      }
      flush();
    }
    bands.forEach(function(b){ var p=sv('polygon',{points:b.join(' '),'class':'band'}); p.style.fill=col; plotG.appendChild(p); });
    var path=sv('path',{d:d||'M0 0','class':'line'+(se.dash?' dash':'')}); path.style.stroke=col; plotG.appendChild(path);
  });
  svg.appendChild(plotG);
  var cross=sv('line',{y1:m.t,y2:H-m.b,'class':'cross'}); cross.style.display='none'; svg.appendChild(cross);
  var dots=spec.series.map(function(se){ var c=sv('circle',{r:4,'class':'dot'}); c.style.fill='var(--s'+se.slot+')'; c.style.display='none'; svg.appendChild(c); return c; });
  var sel=sv('rect',{y:m.t,height:ph,'class':'sel'}); sel.style.display='none'; svg.appendChild(sel);
  var ov=sv('rect',{x:m.l,y:0,width:pw,height:H,fill:'transparent'}); ov.style.cursor='crosshair'; svg.appendChild(ov);
  box.appendChild(svg);
  var tip=h('div','tip'); tip.hidden=true; box.appendChild(tip);
  function px2t(x){ return sc.inv((Math.min(Math.max(x,m.l),m.l+pw)-m.l)/pw*sc.total); }
  function localX(e){ var rr=svg.getBoundingClientRect(); return (e.clientX-rr.left)*(W/rr.width); }
  var dragFrom=null;
  ov.addEventListener('pointerdown', function(e){ dragFrom=localX(e); ov.setPointerCapture(e.pointerId); });
  ov.addEventListener('pointerup', function(e){
    if(dragFrom==null) return; var x=localX(e), a=Math.min(dragFrom,x), b=Math.max(dragFrom,x); dragFrom=null; sel.style.display='none';
    if(b-a>6) g.set([px2t(a), px2t(b)]);
  });
  ov.addEventListener('dblclick', function(){ g.set(null); });
  ov.addEventListener('pointermove', function(e){
    var x=localX(e);
    if(dragFrom!=null){ sel.setAttribute('x',Math.min(dragFrom,x)); sel.setAttribute('width',Math.abs(x-dragFrom)); sel.style.display=''; }
    var t=px2t(x);
    cross.setAttribute('x1',X(t)); cross.setAttribute('x2',X(t)); cross.style.display='';
    tip.textContent=''; tip.appendChild(h('div','tip-time',tFull(t)));
    vis.forEach(function(s,i){
      var se=s.se, k=nearestIdx(s.T,t), v=se.v[k], ok=v!=null && Math.abs(s.T[k]-t) < (t1-t0)/pw*30;
      var row=h('div','tip-row'); row.appendChild(legendKey(se));
      row.appendChild(h('b',null, ok? fv(spec.unit,v) : '–'));
      if(ok && se.lo && se.lo[k]!=null && se.hi[k]!==se.lo[k]) row.appendChild(h('span','tip-name','('+fv(spec.unit,se.lo[k])+' – '+fv(spec.unit,se.hi[k])+')'));
      row.appendChild(h('span','tip-name',se.name)); tip.appendChild(row);
      if(ok){ dots[i].setAttribute('cx',X(s.T[k])); dots[i].setAttribute('cy',Y(v)); dots[i].style.display=''; } else dots[i].style.display='none';
    });
    tip.hidden=false;
    var rr=svg.getBoundingClientRect(), pxx=x*(rr.width/W), tw=tip.offsetWidth;
    tip.style.left=(pxx+14+tw>rr.width? Math.max(0,pxx-14-tw) : pxx+14)+'px';
  });
  ov.addEventListener('pointerleave', function(){ tip.hidden=true; cross.style.display='none'; dots.forEach(function(d){ d.style.display='none'; }); });
};

// ---------------------------------------------------------------- one point per run
var currentRun=null;
/**
 * One point per run. spec.get draws one line; spec.series [{name, get, color}] several on one axis (same unit);
 * spec.range {from, to} a bar per run from one value to the other (hollow dot = from, filled = to);
 * spec.tips [{name, unit, get}] numbers that are only shown in the tooltip.
 */
function RunChart(host, spec){ this.host=host; this.spec=spec; drawables.push(this); this.draw(); }
RunChart.prototype.draw=function(){
  var spec=this.spec, host=this.host, runs=D.runs, n=runs.length;
  host.textContent='';
  var series=spec.series || (spec.get? [{name:spec.title, get:spec.get, color:'var(--s1)'}] : []), range=spec.range||null, tips=spec.tips||[];
  var head=h('div','chart-head'); head.appendChild(h('h4',null,spec.title));
  if(series.length>1 || range){
    var lg=h('div','legend');
    series.forEach(function(se){ var it=h('span','lg-item'), k=h('span','lg-key'); k.style.setProperty('--c',se.color); it.appendChild(k); it.appendChild(document.createTextNode(se.name)); lg.appendChild(it); });
    if(range) [['lg-dot hollow',range.from.name],['lg-dot',range.to.name]].forEach(function(x){ var it=h('span','lg-item'), k=h('span',x[0]); k.style.setProperty('--c','var(--s1)'); it.appendChild(k); it.appendChild(document.createTextNode(x[1])); lg.appendChild(it); });
    head.appendChild(lg);
  }
  host.appendChild(head);
  var box=h('div','plot'); host.appendChild(box);
  var W=Math.max(280, Math.floor(box.getBoundingClientRect().width)), H=170, m={l:64,r:12,t:10,b:24}, pw=W-m.l-m.r, ph=H-m.t-m.b;
  function ok(v){ return v!=null && isFinite(v); }
  var S=series.map(function(se){ return runs.map(se.get); }), RF=range? runs.map(range.from.get) : null, RT=range? runs.map(range.to.get) : null;
  var v0=0, v1=-Infinity;
  function ext(v){ if(ok(v)){ if(v>v1) v1=v; if(v<v0) v0=v; } }
  S.forEach(function(a){ a.forEach(ext); }); if(range){ RF.forEach(ext); RT.forEach(ext); }
  if(!isFinite(v1)){ box.appendChild(h('p','muted','No data')); return; }
  if(v1<=v0) v1=v0+1;
  var yt=yTicks(v0,v1,spec.unit==='mbh'||spec.unit==='bps'?'bytes':spec.unit), ylo=yt[0], yhi=yt[yt.length-1];
  function X(i){ return m.l+(n===1? pw/2 : i/(n-1)*pw); }
  function Y(v){ return m.t+(1-(v-ylo)/(yhi-ylo))*ph; }
  var svg=sv('svg',{viewBox:'0 0 '+W+' '+H, width:W, height:H, role:'img'}); svg.setAttribute('aria-label', spec.title);
  var ystep=yt.length>1? yt[1]-yt[0] : 1, dec=Math.min(3,Math.max(0,-Math.floor(Math.log10(ystep)+1e-9)));
  function fmtFor(unit){ return unit==='dur'? function(v){ return dur(v); } : unit==='mbh'? function(v){ return (v>0?'+':'')+bytes(v)+'/h'; } : unit==='bps'? function(v){ return bytes(v)+'/s'; }
    : unit==='pct'? function(v){ return v.toFixed(dec)+' %'; } : function(v){ return fv(unit,v); }; }
  var tickFmt=fmtFor(spec.unit);
  yt.forEach(function(v){
    svg.appendChild(sv('line',{x1:m.l,x2:W-m.r,y1:Y(v),y2:Y(v),'class':v===0||v===ylo?'axis':'grid'}));
    var tx=sv('text',{x:m.l-6,y:Y(v)+4,'class':'tick','text-anchor':'end'}); tx.textContent=spec.unit==='dur'? durTick(v) : tickFmt(v); svg.appendChild(tx);
  });
  var every=Math.max(1,Math.ceil(n/Math.max(2,Math.floor(pw/90))));
  for(var i=0;i<n;i+=every){ var tx=sv('text',{x:X(i),y:H-6,'class':'tick','text-anchor':'middle'}); tx.textContent=tDay(runs[i].start); svg.appendChild(tx); }
  var r0=n>60? 2.5 : 3.5;
  if(range) for(var j=0;j<n;j++){
    var a=RF[j], b=RT[j];
    if(ok(a) && ok(b)){ var bar=sv('line',{x1:X(j),x2:X(j),y1:Y(a),y2:Y(b),'class':'range'}); bar.style.stroke='var(--s1)'; svg.appendChild(bar); }
    if(ok(a) && n<=150){ var ca=sv('circle',{cx:X(j),cy:Y(a),r:r0,'class':'dot hollow'}); ca.style.stroke='var(--s1)'; svg.appendChild(ca); }
    if(ok(b)){ var cb=sv('circle',{cx:X(j),cy:Y(b),r:r0,'class':'dot'}); cb.style.fill='var(--s1)'; svg.appendChild(cb); }
  }
  S.forEach(function(vals,si){
    var d='', pen=false, color=series[si].color;
    vals.forEach(function(v,i){ if(!ok(v)){ pen=false; return; } d+=(pen?'L':'M')+X(i).toFixed(1)+' '+Y(v).toFixed(1); pen=true; });
    var path=sv('path',{d:d||'M0 0','class':'line'}); path.style.stroke=color; svg.appendChild(path);
    if(n<=150) vals.forEach(function(v,i){ if(!ok(v)) return; var c=sv('circle',{cx:X(i),cy:Y(v),r:r0,'class':'dot'}); c.style.fill=color; svg.appendChild(c); });
  });
  function mainValue(i){ return range? RT[i] : S.length? S[0][i] : null; }
  var ci=runs.findIndex(function(r){ return r.key===currentRun; });
  if(ci>=0 && ok(mainValue(ci))) svg.appendChild(sv('circle',{cx:X(ci),cy:Y(mainValue(ci)),r:6,'class':'cur'}));
  var ring=sv('circle',{r:6,'class':'cur'}); ring.style.display='none'; svg.appendChild(ring);
  var ov=sv('rect',{x:m.l-8,y:0,width:pw+16,height:H,fill:'transparent','class':'pick'}); svg.appendChild(ov);
  box.appendChild(svg);
  var tip=h('div','tip'); tip.hidden=true; box.appendChild(tip);
  function idx(e){ var rr=svg.getBoundingClientRect(), x=(e.clientX-rr.left)*(W/rr.width); return n===1?0:Math.max(0,Math.min(n-1,Math.round((x-m.l)/pw*(n-1)))); }
  function row(color, value, name, hollow){
    var rw=h('div','tip-row');
    if(color){ var k=h('span', hollow===undefined? 'lg-key' : 'lg-dot'+(hollow?' hollow':'')); k.style.setProperty('--c',color); rw.appendChild(k); }
    rw.appendChild(h('b',null,value)); rw.appendChild(h('span','tip-name',name)); tip.appendChild(rw);
  }
  ov.addEventListener('pointermove', function(e){
    var i=idx(e), r=runs[i];
    tip.textContent=''; tip.appendChild(h('div','tip-time','Run started '+tFull(r.start)+' · ran '+dur(r.end-r.start)));
    if(range){ row('var(--s1)', ok(RF[i])? tickFmt(RF[i]) : '–', range.from.name, true); row('var(--s1)', ok(RT[i])? tickFmt(RT[i]) : '–', range.to.name, false); }
    S.forEach(function(vals,si){ row(series.length>1? series[si].color : null, ok(vals[i])? tickFmt(vals[i]) : '–', series.length>1? series[si].name : ''); });
    tips.forEach(function(t){ var v=t.get(r); row(null, ok(v)? fmtFor(t.unit)(v) : '–', t.name); });
    tip.appendChild(h('div','tip-name','Click to open the run'));
    tip.hidden=false;
    var mv=mainValue(i);
    if(ok(mv)){ ring.setAttribute('cx',X(i)); ring.setAttribute('cy',Y(mv)); ring.style.display=''; } else ring.style.display='none';
    var rr=svg.getBoundingClientRect(), pxx=X(i)*(rr.width/W), tw=tip.offsetWidth;
    tip.style.left=(pxx+14+tw>rr.width? Math.max(0,pxx-14-tw) : pxx+14)+'px';
  });
  ov.addEventListener('pointerleave', function(){ tip.hidden=true; ring.style.display='none'; });
  ov.addEventListener('click', function(e){ openRun(runs[idx(e)].key, true); });
};

