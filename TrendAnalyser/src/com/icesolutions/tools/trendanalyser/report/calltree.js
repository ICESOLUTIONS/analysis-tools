// The call tree of application threads, as an expandable table (default) or as a flame graph.
// Both share the controls: measure (CPU / samples / waiting), search, and the view switch.
// ---------------------------------------------------------------- the tree

/**
 * Parses the preorder node list and collapses chains: a run of application methods where each has exactly
 * one callee (filters, wrappers) becomes one node with several names. Nothing is lost: counts are
 * inclusive and the chain's last method keeps its callees.
 */
function parseCallTree(fl){
  var N=fl.nodes, names=fl.names, p=0;
  function rd(parent){
    var nd={names:[N[p]<0? 'All application threads' : names[N[p]]], kind:N[p+1], s:N[p+2], c:N[p+3], w:N[p+4], a:N[p+5], kids:[], parent:parent, open:false};
    var k=N[p+6]; p+=7;
    for(var i=0;i<k;i++) nd.kids.push(rd(nd));
    return nd;
  }
  function collapse(n){
    while(n.kind===1 && n.kids.length===1 && n.kids[0].kind===1){
      var c=n.kids[0]; n.names=n.names.concat(c.names); n.kids=c.kids;
      n.kids.forEach(function(k){ k.parent=n; });
    }
    n.kids.forEach(collapse);
  }
  var root=rd(null); collapse(root);
  return root;
}
function ctLast(n){ return n.names[n.names.length-1]; }
function ctKindColor(n){ return n.kind===0? 'var(--flame-root)' : n.kind===1? 'var(--flame-app)' : 'var(--flame-lib)'; }
/** A share in percent: "53 %", "9.9 %", "< 0.1 %". */
function ctPct(p){ return p<0.05? '< 0.1 %' : (p<10? p.toFixed(1) : Math.round(p))+' %'; }
var CT_MEASURES=[['c','CPU time, estimated (RUNNABLE)','ms'],['s','All samples (wall clock)','int'],['w','Waiting (BLOCKED / WAITING)','int'],['a','Allocation, estimated','bytes']];

// ---------------------------------------------------------------- the component
/** opts.marks: {method: CRITICAL|WARNING|INFO} for methods behind a finding; they are marked in the tree. */
function CallTreeView(host, fl, opts){
  this.host=host; drawables.push(this);
  this.marks=(opts && opts.marks) || {};
  this.root=parseCallTree(fl);
  this.metric=this.root.c>0? 'c' : 's';
  this.query=''; this.mode='tree'; this.focus=this.root;
  var self=this, bar=h('div','flame-bar');
  var views=h('div','chips'); views.style.margin='0';
  this.viewBtns=[['tree','Tree'],['flame','Flame graph']].map(function(v){
    var b=h('button',null,v[1]); b.onclick=function(){ self.mode=v[0]; self.syncButtons(); self.draw(); }; views.appendChild(b); return {b:b, v:v[0]};
  });
  bar.appendChild(views);
  var sel=h('select'); CT_MEASURES.filter(function(o){ return o[0]!=='a' || self.root.a>0; }).forEach(function(o){ var op=h('option',null,o[1]); op.value=o[0]; if(o[0]===self.metric) op.selected=true; sel.appendChild(op); });
  sel.onchange=function(){ self.metric=sel.value; self.autoOpen(); self.draw(); };
  var lab=h('label',null,'Measure '); lab.appendChild(sel); bar.appendChild(lab);
  var inp=h('input'); inp.type='search'; inp.placeholder='Find method, e.g. Order.get';
  inp.oninput=function(){ self.setQuery(inp.value); };
  bar.appendChild(inp); this.input=inp;
  this.match=h('span','muted'); bar.appendChild(this.match);
  var lg=h('div','legend');
  [['flame-root','Endpoint / thread group'],['flame-app','Application code'],['flame-lib','Library / JDK code it is in'],['flame-hit','Search match']].forEach(function(x){ var it=h('span','lg-item'), k=h('span','lg-box'); k.style.setProperty('--c','var(--'+x[0]+')'); it.appendChild(k); it.appendChild(document.createTextNode(x[1])); lg.appendChild(it); });
  bar.appendChild(lg);
  host.appendChild(bar);
  this.crumbs=h('div','crumbs'); host.appendChild(this.crumbs);
  this.box=h('div','ct-box'); host.appendChild(this.box);
  this.tip=h('div','tip'); this.tip.hidden=true; this.tip.style.position='fixed'; host.appendChild(this.tip);
  this.syncButtons(); this.autoOpen(); this.draw();
}
CallTreeView.prototype.val=function(n){ return n[this.metric]; };
CallTreeView.prototype.unit=function(){ return this.metric==='c'? 'ms' : this.metric==='a'? 'bytes' : 'int'; };
CallTreeView.prototype.syncButtons=function(){ var m=this.mode; this.viewBtns.forEach(function(x){ x.b.setAttribute('aria-pressed', x.v===m); }); };
CallTreeView.prototype.isHit=function(n){
  var q=this.query; if(!q || n.kind===0) return false;
  for(var i=0;i<n.names.length;i++) if(n.names[i].toLowerCase().indexOf(q)>=0) return true;
  return false;
};
/** Opens the branches that carry the time: everything with at least 10 % of the total, and the heaviest path to its end. */
CallTreeView.prototype.autoOpen=function(){
  var self=this, total=this.val(this.root);
  (function reset(n){ n.open=false; n.showAll=false; n.kids.forEach(reset); })(this.root);
  if(total<=0) return;
  (function open(n){ n.kids.forEach(function(k){ if(self.val(k)>=0.1*total){ k.open=true; open(k); } }); })(this.root);
  for(var n=this.root; n && n.kids.length; ){
    var best=null; n.kids.forEach(function(k){ if(!best || self.val(k)>self.val(best)) best=k; });
    if(!best || self.val(best)<=0) break;
    n.open=true; n=best;
  }
  // and the way to every method behind a finding, where its heaviest occurrence is, so the marks are in view
  var flagged=[];
  (function find(n, path){ if(self.markOf(n)) flagged.push(path.concat([n])); n.kids.forEach(function(k){ find(k, path.concat([n])); }); })(this.root, []);
  var byMethod={};
  flagged.forEach(function(p){ var n=p[p.length-1], k=n.names.join('>'); if(!byMethod[k] || self.val(n)>self.val(byMethod[k][byMethod[k].length-1])) byMethod[k]=p; });
  Object.keys(byMethod).forEach(function(k){ byMethod[k].slice(0,-1).forEach(function(a){ a.open=true; }); });
};
/** The most urgent mark of the methods a node stands for (a collapsed chain stands for several), or null. */
CallTreeView.prototype.markOf=function(n){
  if(n.kind!==1) return null;
  var best=null, order={CRITICAL:0, WARNING:1, INFO:2}, marks=this.marks;
  n.names.forEach(function(nm){ var m=marks[nm]; if(m && (best==null || order[m]<order[best])) best=m; });
  return best;
};
/** Finds a method: opens every branch that contains it and highlights it. */
CallTreeView.prototype.search=function(q){ this.input.value=q; this.setQuery(q); };
CallTreeView.prototype.setQuery=function(q){
  var self=this; this.query=q.trim().toLowerCase();
  if(this.query){
    (function walk(n){ n.kids.forEach(function(k){ if(self.isHit(k)) for(var a=k.parent; a; a=a.parent){ a.open=true; a.showAll=true; } walk(k); }); })(this.root);
  }
  this.draw();
};
CallTreeView.prototype.draw=function(){
  var total=this.val(this.root);
  this.box.textContent=''; this.crumbs.textContent='';
  if(total<=0){ this.box.appendChild(h('p','muted','No samples for this measure.')); this.match.textContent=''; return; }
  var self=this, matched=0;
  if(this.query) (function cnt(n, inHit){ var hit=self.isHit(n); if(hit && !inHit) matched+=self.val(n); n.kids.forEach(function(k){ cnt(k, inHit||hit); }); })(this.root, false);
  this.match.textContent = this.query? 'Matches: '+(100*matched/total).toFixed(1)+' % of all' : (this.mode==='tree'? 'Click a row to open or close it.' : 'Click a frame to zoom in.');
  if(this.mode==='tree') this.drawTree(total); else this.drawFlame(total);
};

// ---------------------------------------------------------------- tree view
/** "AuthFilter.doFilter › NamingFilter.doFilter › OrderResource.search" with the last method in bold. */
function ctNameEl(n){
  var d=h('span','ct-name');
  if(n.kind===0){ d.appendChild(h('b',null,n.names[0])); return d; }
  var short=n.names.map(shortM), last=short[short.length-1];
  if(short.length>1){
    var via=short.slice(0,-1);
    d.appendChild(h('span','ct-via',(via.length>3? via[0]+' › … '+(via.length-2)+' more › '+via[via.length-1] : via.join(' › '))+' › '));
  }
  d.appendChild(h(n.kind===2? 'i':'b',null,last));
  d.title=n.names.join('\n  → ');
  return d;
}
CallTreeView.prototype.drawTree=function(total){
  var self=this, unit=this.unit(), measure=CT_MEASURES.filter(function(m){ return m[0]===self.metric; })[0];
  var tb=h('table','ct'), head=h('tr');
  [['Code path',''],['Total','num'],['Self','num'],[measure[0]==='c'? 'CPU' : measure[0]==='s'? 'Samples' : measure[0]==='a'? 'Allocated' : 'Waiting','num v']].forEach(function(c){ head.appendChild(h('th',c[1]||null,c[0])); });
  var thead=h('thead'); thead.appendChild(head); tb.appendChild(thead);
  var body=h('tbody'); tb.appendChild(body);
  function kidsOf(n){ return n.kids.filter(function(k){ return self.val(k)>0; }).sort(function(a,b){ return self.val(b)-self.val(a); }); }
  function row(n, depth){
    var v=self.val(n), kids=kidsOf(n), kidsV=kids.reduce(function(s,k){ return s+self.val(k); },0);
    var tr=h('tr','ct-row'+(self.isHit(n)? ' hit' : '')), mk=self.markOf(n);
    var td=h('td','ct-n'), cell=h('div','ct-cell'); td.style.paddingLeft='min('+(depth*16)+'px, 40%)';
    cell.appendChild(h('span','ct-tog', kids.length? (n.open? '▾' : '▸') : ''));
    var chip=h('span','ct-chip'); chip.style.setProperty('--c', ctKindColor(n)); cell.appendChild(chip);
    if(mk){ var ic=sevIcon(mk); ic.title=sevLabel(mk)+': this method is behind a finding (growing share)'; cell.appendChild(ic); }
    cell.appendChild(ctNameEl(n)); td.appendChild(cell); tr.appendChild(td);
    var pct=100*v/total, tdT=h('td','num ct-bar'), barI=h('i'); barI.style.width='calc((100% - 10px) * '+Math.min(1,pct/100).toFixed(4)+')'; tdT.appendChild(barI); tdT.appendChild(h('span',null,ctPct(pct))); tr.appendChild(tdT);
    var selfPct=100*(v-kidsV)/total; tr.appendChild(h('td','num muted', v-kidsV>0? ctPct(selfPct) : '–'));
    tr.appendChild(h('td','num v', fv(unit, v)));
    if(kids.length) tr.onclick=function(){ n.open=!n.open; self.draw(); };
    body.appendChild(tr);
    if(n.open) rows(n, kids, depth+1);
  }
  function rows(n, kids, depth){
    var shown=kids, rest=[];
    if(!n.showAll){
      shown=kids.filter(function(k,i){ return i<20 && (i<3 || self.val(k)>=0.005*total); });
      rest=kids.slice(shown.length);
    }
    shown.forEach(function(k){ row(k, depth); });
    if(rest.length){
      var restV=rest.reduce(function(s,k){ return s+self.val(k); },0), tr=h('tr','ct-more'), td=h('td');
      td.colSpan=4; td.style.paddingLeft='min('+(depth*16+20)+'px, 40%)';
      td.textContent='… '+rest.length+' more, '+ctPct(100*restV/total)+' together';
      tr.appendChild(td); tr.onclick=function(){ n.showAll=true; self.draw(); }; body.appendChild(tr);
    }
  }
  rows(this.root, kidsOf(this.root), 0);
  this.box.appendChild(tb);
};

// ---------------------------------------------------------------- flame graph view
function ctFlameLabel(n){
  if(n.kind===0) return n.names[0];
  var last=shortM(ctLast(n));
  return n.names.length>1? '… › '+last : last;   // the most specific end first; the tooltip has the whole chain
}
CallTreeView.prototype.drawFlame=function(total){
  var self=this, focus=this.focus, box=this.box, tip=this.tip, unit=this.unit();
  function val(n){ return self.val(n); }
  if(val(focus)<=0 && focus!==this.root) this.focus=focus=this.root;
  var anc=[]; for(var a=focus; a; a=a.parent) anc.unshift(a);
  anc.forEach(function(n,i){ if(i) self.crumbs.appendChild(document.createTextNode(' › ')); var b=h('button',null,i===0?'all':shortM(ctLast(n))); b.onclick=function(){ self.focus=n; self.draw(); }; self.crumbs.appendChild(b); });
  var W=Math.max(300, Math.floor(box.getBoundingClientRect().width)-2), RH=18;
  var svg=sv('svg',{width:W}), maxDepth=0;
  function rect(n, x, w, depth, cls){
    var y=depth*RH, r=sv('rect',{x:x.toFixed(1),y:y,width:Math.max(0.5,w-0.5).toFixed(1),height:RH-1});
    if(cls) r.setAttribute('class',cls);
    r.style.fill = self.isHit(n)? 'var(--flame-hit)' : ctKindColor(n);
    r.addEventListener('click', function(){ if(val(n)>0){ self.focus=n; self.draw(); } });
    r.addEventListener('pointermove', function(e){
      var kidsV=n.kids.reduce(function(s,k){ return s+val(k); },0);
      tip.textContent=''; n.names.forEach(function(nm,i){ tip.appendChild(h('div',i===n.names.length-1? null : 'tip-name',(i? '→ ' : '')+nm)); });
      [['Total', fv(unit,val(n))+' · '+(100*val(n)/total).toFixed(1)+' % of all'],['Self', fv(unit,val(n)-kidsV)],
       ['Samples / CPU / waiting', F.int(n.s)+' · '+F.ms(n.c)+' · '+F.int(n.w)]].concat(n.a>0? [['Allocated (est.)', bytes(n.a)]] : []).forEach(function(x){ var r2=h('div','tip-row'); r2.appendChild(h('span','tip-name',x[0])); r2.appendChild(h('b',null,x[1])); tip.appendChild(r2); });
      tip.hidden=false;
      var tw=tip.offsetWidth, left=e.clientX+14; if(left+tw>window.innerWidth-8) left=Math.max(8,e.clientX-14-tw);
      tip.style.left=left+'px'; tip.style.top=(e.clientY+14)+'px';
    });
    r.addEventListener('pointerleave', function(){ tip.hidden=true; });
    svg.appendChild(r);
    if(w>40){
      var chars=Math.floor((w-6)/6.6), pct=100*val(n)/total, label=ctFlameLabel(n);
      if(w>140) label+='  '+ctPct(pct);
      if(label.length>chars) label=label.slice(0,Math.max(0,chars-1))+'…';
      if(chars>=3){ var t=sv('text',{x:(x+3).toFixed(1),y:y+13}); t.textContent=label; svg.appendChild(t); }
    }
    if(depth>maxDepth) maxDepth=depth;
  }
  anc.slice(0,-1).forEach(function(n,i){ rect(n,0,W,i,'anc'); });
  (function layout(n, x, w, depth){
    if(w<0.6) return;
    rect(n,x,w,depth);
    var kids=n.kids.filter(function(k){ return val(k)>0; }).sort(function(a,b){ return val(b)-val(a); }), cx=x, nv=Math.max(1,val(n));
    kids.forEach(function(k){ var cw=w*val(k)/nv; layout(k,cx,cw,depth+1); cx+=cw; });
  })(focus,0,W,anc.length-1);
  svg.setAttribute('height',(maxDepth+1)*RH); svg.setAttribute('viewBox','0 0 '+W+' '+((maxDepth+1)*RH));
  var wrap=h('div','flame'); wrap.appendChild(svg); box.appendChild(wrap);
};
