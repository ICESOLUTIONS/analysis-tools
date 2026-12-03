// Sortable, pageable tables, sparklines and tiles.
// ---------------------------------------------------------------- tables
function spark(vals){
  var W=90, H=20, s=sv('svg',{width:W,height:H,'class':'spark'}), mx=0, n=vals.length;
  vals.forEach(function(v){ if(v!=null && v>mx) mx=v; });
  if(!n || mx<=0) return s;
  var pts=[], segs=[];
  vals.forEach(function(v,i){ if(v==null){ if(pts.length) segs.push(pts); pts=[]; return; } pts.push((n===1?W/2:i/(n-1)*(W-2)+1).toFixed(1)+','+(H-1-v/mx*(H-3)).toFixed(1)); });
  if(pts.length) segs.push(pts);
  segs.forEach(function(p){ if(p.length===1) p.push(p[0]); s.appendChild(sv('polyline',{points:p.join(' ')})); });
  var t=sv('title',{}); var fst=vals.find(function(v){ return v!=null; }), lst=vals.slice().reverse().find(function(v){ return v!=null; });
  t.textContent=fv('share',fst)+' → '+fv('share',lst)+' (max '+fv('share',mx)+')'; s.appendChild(t);
  return s;
}
/**
 * A sortable table. spec.marks (per row: CRITICAL, WARNING, INFO or null) highlights the rows behind a finding.
 * opts: sortCol, per (rows per page), onRow, rowClass, cell, noTitle (the title is shown by a fold around it).
 */
function table(spec, opts){
  opts=opts||{};
  if(spec.marks) spec.rows.forEach(function(r,i){ r.mark=spec.marks[i]; });
  var wrap=h('div','tbl'+(spec.cols.length>4?' wide':'')); if(!opts.noTitle) wrap.appendChild(h('h4',null,spec.title));
  if(spec.note) wrap.appendChild(h('p','note',spec.note));
  if(!spec.rows.length){ wrap.appendChild(h('p','muted','Nothing found.')); return wrap; }
  var rows=spec.rows.slice(), sortCol=opts.sortCol==null? -1 : opts.sortCol, asc=false, page=0, per=opts.per||0;
  var tb=h('table'), thead=h('thead'), tr=h('tr'), body=h('tbody'), pager=h('div','pager');
  var ths=spec.cols.map(function(c,i){
    var th=h('th', c.fmt!=='text'&&c.fmt!=='code'&&c.fmt!=='spark'?'num':null, c.name);
    th.onclick=function(){ if(sortCol===i) asc=!asc; else { sortCol=i; asc=(c.fmt==='text'||c.fmt==='code'); } page=0; render(); };
    tr.appendChild(th); return th;
  });
  thead.appendChild(tr); tb.appendChild(thead); tb.appendChild(body); wrap.appendChild(tb); if(per) wrap.appendChild(pager);
  function key(r){ var v=r[sortCol]; if(spec.cols[sortCol].fmt==='spark'){ return Array.isArray(v)&&v.length? (v[v.length-1]||0) : -1; } return v==null||(typeof v==='number'&&!isFinite(v))? (asc?Infinity:-Infinity) : v; }
  function render(){
    if(sortCol>=0) rows.sort(function(a,b){ var x=key(a), y=key(b); var c= typeof x==='string'? String(x).localeCompare(String(y)) : x-y; return asc? c : -c; });
    ths.forEach(function(th,i){ th.className=(th.className.indexOf('num')>=0?'num ':'')+(i===sortCol?'sorted'+(asc?' asc':''):''); });
    body.textContent='';
    var from=per? page*per : 0, to=per? Math.min(rows.length, from+per) : rows.length;
    rows.slice(from,to).forEach(function(r){
      var row=h('tr');
      if(opts.rowClass) row.className=opts.rowClass(r)||'';
      if(r.mark){ row.className+=' flag flag-'+r.mark; row.title=sevLabel(r.mark)+': behind a finding of this run'; }
      if(opts.onRow){ row.className+=' clickable'; row.onclick=function(){ opts.onRow(r); }; }
      spec.cols.forEach(function(col,i){
        var v=r[i], f=col.fmt, td;
        if(f==='spark'){ td=h('td'); td.appendChild(spark(v||[])); }
        else td=h('td', f==='code'?'code': f==='text'?null:'num', opts.cell? opts.cell(i,v,r) : fv(f,v));
        if(i===0 && r.mark) td.insertBefore(sevIcon(r.mark), td.firstChild);
        row.appendChild(td);
      });
      body.appendChild(row);
    });
    if(per){
      pager.textContent='';
      var pages=Math.ceil(rows.length/per);
      var p=h('button',null,'‹ Prev'); p.disabled=page===0; p.onclick=function(){ page--; render(); };
      var nx=h('button',null,'Next ›'); nx.disabled=page>=pages-1; nx.onclick=function(){ page++; render(); };
      pager.appendChild(h('span',null,(from+1)+'–'+to+' of '+rows.length)); pager.appendChild(p); pager.appendChild(nx);
    }
  }
  wrap.refresh=function(newRows){ if(newRows) rows=newRows.slice(); page=0; render(); };
  wrap.showRow=function(pred){ if(!per) return; var i=rows.findIndex(pred); if(i>=0){ page=Math.floor(i/per); render(); } };
  render();
  return wrap;
}
function tiles(parent, list){
  var g=h('div','tiles'); parent.appendChild(g);
  list.forEach(function(t){ var c=h('div','tile'); c.appendChild(h('div','l',t.label)); c.appendChild(h('div','v',fv(t.fmt,t.value))); if(t.sub) c.appendChild(h('div','s',t.sub)); g.appendChild(c); });
}


// ---------------------------------------------------------------- folding blocks
function sevLabel(sev){ return sev.charAt(0)+sev.slice(1).toLowerCase(); }
/** The severity shape alone (square, triangle, circle), for a highlighted row or a node in the call tree. */
function sevIcon(sev){ var s=h('span','sev mini '+sev); s.appendChild(h('i')); s.title=sevLabel(sev); return s; }
/** {CRITICAL: n, WARNING: n, INFO: n} from a list of marks (nulls ignored). */
function markCounts(marks){ var c={CRITICAL:0, WARNING:0, INFO:0}; (marks||[]).forEach(function(m){ if(m && c[m]!=null) c[m]++; }); return c; }

/**
 * A block that folds: a summary line (title, a short description, how many rows are behind findings) and content
 * that is built when the block is first opened, so charts get their real width. Whether a block is open is
 * remembered per title (in this browser), so it stays the same from run to run. Starts folded.
 */
function fold(parent, title, meta, counts, build){
  var d=h('details','fold'), s=h('summary');
  s.appendChild(h('span','fold-title',title));
  if(meta) s.appendChild(h('span','fold-meta',meta));
  if(counts) [['CRITICAL','critical','critical'],['WARNING','warning','warnings'],['INFO','info','info']].forEach(function(x){
    var n=counts[x[0]]; if(!n) return;
    var b=h('span','sev '+x[0]); b.appendChild(h('i')); b.appendChild(document.createTextNode(n+' '+(n===1? x[1] : x[2]))); s.appendChild(b);
  });
  var body=h('div','fold-body'), built=false;
  d.appendChild(s); d.appendChild(body); parent.appendChild(d);
  function ensure(){ if(!built){ built=true; build(body); } }
  var key='fold:'+title, stored=null;
  try{ stored=localStorage.getItem(key); }catch(e){}
  if(stored==='1'){ d.open=true; ensure(); }
  d.addEventListener('toggle', function(){
    if(d.open){ ensure(); drawables.forEach(function(x){ if(body.contains(x.host)) x.draw(); }); }
    try{ localStorage.setItem(key, d.open? '1' : '0'); }catch(e){}
  });
  d.openNow=function(){ d.open=true; ensure(); };
  return d;
}
/** A list of folds with "Open all" and "Fold all"; returns the list to add folds to. */
function folds(parent){
  var bar=h('div','fold-ctl no-print'), list=h('div','folds');
  [['Open all',true],['Fold all',false]].forEach(function(x){
    var b=h('button','runlink',x[0]); b.onclick=function(){ list.querySelectorAll(':scope > details.fold').forEach(function(d){ if(x[1]) d.openNow(); else d.open=false; }); };
    bar.appendChild(b);
  });
  parent.appendChild(bar); parent.appendChild(list);
  return list;
}
