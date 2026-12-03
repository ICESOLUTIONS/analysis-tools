// ---------------------------------------------------------------- core
// The page data (D), DOM helpers, number and time formats. All scripts share one scope, in the order of HtmlReport.SCRIPTS.
var D = JSON.parse(document.getElementById('trend-data').textContent);
var NS = 'http://www.w3.org/2000/svg';
var MON = ['Jan','Feb','Mar','Apr','May','Jun','Jul','Aug','Sep','Oct','Nov','Dec'];
function h(tag, cls, text){ var e=document.createElement(tag); if(cls) e.className=cls; if(text!=null) e.textContent=text; return e; }
function sv(tag, attrs){ var e=document.createElementNS(NS,tag); for(var k in attrs) e.setAttribute(k, attrs[k]); return e; }
function pad(n){ return (n<10?'0':'')+n; }
function tFull(t){ var d=new Date(t); return d.getFullYear()+'-'+pad(d.getMonth()+1)+'-'+pad(d.getDate())+' '+pad(d.getHours())+':'+pad(d.getMinutes()); }
function tHM(t){ var d=new Date(t); return pad(d.getHours())+':'+pad(d.getMinutes()); }
function tDay(t){ var d=new Date(t); return d.getDate()+' '+MON[d.getMonth()]; }
function dur(ms){ if(ms==null||ms<0) return '–'; if(ms<0.5) return '0s'; if(ms<999.5) return Math.round(ms)+' ms';
  if(ms<60000){ var s=ms/1000; return (s<9.95 && Math.round(s*10)%10? s.toFixed(1) : Math.round(s))+'s'; } var m=Math.round(ms/60000), d=Math.floor(m/1440); m-=d*1440; var hh=Math.floor(m/60); m-=hh*60; return d? d+'d '+hh+'h' : hh? hh+'h '+m+'m' : m+'m'; }
/** A duration as an axis label: "0" for zero, and "10h" rather than "10h 0m". */
function durTick(ms){
  if(ms===0) return '0';
  if(ms>=60000 && ms<3600e3 && ms%60000) return Math.floor(ms/60000)+'m '+Math.round(ms%60000/1000)+'s';   // dur() rounds to minutes
  return dur(ms).replace(/ 0[mh]$/,'');
}
function bytes(v){ var a=Math.abs(v), s=v<0?'-':''; if(a>=1073741824) return s+(a/1073741824).toFixed(a>=10737418240?1:2)+' GB'; if(a>=1048576) return s+(a/1048576).toFixed(a>=104857600?0:1)+' MB'; if(a>=1024) return s+Math.round(a/1024)+' KB'; return s+Math.round(a)+' B'; }
var F = {
  bytes: bytes,
  // as many decimals as it takes: 42 %, 4.2 %, 0.42 %, 0.0042 %; never "0.0 %" for something that is not nothing
  pct: function(v){ var a=Math.abs(v); if(a===0) return '0 %'; var d= a>=10? 0 : a>=1? 1 : a>=0.1? 2 : Math.min(6, 1-Math.floor(Math.log10(a))); return v.toFixed(d)+' %'; },
  int: function(v){ return Math.round(v).toLocaleString('en-US'); },
  num: function(v){ return Math.abs(v)>=100? Math.round(v).toLocaleString('en-US') : (Math.round(v*10)/10).toString(); },
  ms: function(v){ return v>=60000? dur(v) : v>=1000? (v/1000).toFixed(v>=10000?0:1)+' s' : Math.round(v)+' ms'; },
  dur: dur, time: tFull, text: String, code: String,
  mbh: function(v){ return (v>0?'+':'')+bytes(v)+'/h'; },
  bps: function(v){ return bytes(v)+'/s'; },
  share: function(v){ return (v*100<10? (v*100).toFixed(1) : Math.round(v*100))+' %'; },
  pp: function(v){ var x=Math.round(v*1000)/10; return (x>0?'+':'')+(x===0?'0.0':x.toFixed(1))+' pp'; }
};
function fv(fmt, v){ if(v==null || (typeof v==='number' && !isFinite(v))) return '–'; return (F[fmt]||String)(v); }
function shortM(m){ var i=m.lastIndexOf('.'); if(i<=0) return m; var j=m.lastIndexOf('.',i-1); return j<0? m : m.slice(j+1); }
function sevBadge(sev){ var s=h('span','sev '+sev); s.appendChild(h('i')); s.appendChild(document.createTextNode(sev.charAt(0)+sev.slice(1).toLowerCase())); return s; }
var SEVR={CRITICAL:0,WARNING:1,INFO:2};
var drawables=[], clipSeq=0;
var rt; window.addEventListener('resize', function(){ clearTimeout(rt); rt=setTimeout(function(){ drawables.forEach(function(d){ if(d.host.offsetParent) d.draw(); }); },150); });

