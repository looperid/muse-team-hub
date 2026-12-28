// Muse Team Hub Electron v0.5.5 — orisinal Nova-Winova.
// Panel akun session partition persisten; probe/antrean/jadwal/keputusan
// hanya berjalan atas tindakan pengguna di UI (kirim selalu konfirmasi UI).
const {app,BrowserWindow,Menu,session,shell,dialog,ipcMain,Notification}=require('electron');
const path=require('path'),fs=require('fs'),https=require('https');
const accountWindows=new Map(); let mainWin=null;
let ST={probes:{},downloads:[],decisions:[],queue:[],vpn:{state:'mati',detail:'Tunnel sistem tidak dibundel di Electron; pakai VPN sistem/proxy per akun.'},ip:{before:'',after:''},proxies:{},schedules:{},vpnGlobal:{on:false,proxy:''},tokenProbe:{}};
const stateFile=()=>path.join(app.getPath('userData'),'native-state.json');
function loadState(){try{Object.assign(ST,JSON.parse(fs.readFileSync(stateFile(),'utf8')))}catch(e){}}
function saveState(){try{fs.writeFileSync(stateFile(),JSON.stringify(ST))}catch(e){}
 if(mainWin&&!mainWin.isDestroyed())mainWin.webContents.send('team:event',JSON.stringify(ST));}
function chromeUA(){const c=process.versions.chrome||'131.0.0.0';const os=process.platform==='darwin'?'Macintosh; Intel Mac OS X 10_15_7':'Windows NT 10.0; Win64; x64';
 return 'Mozilla/5.0 ('+os+') AppleWebKit/537.36 (KHTML, like Gecko) Chrome/'+c+' Safari/537.36';}
const OK_ORIGIN=/^https:\/\/([^/]+\.)?(muse\.ai|meta\.com|facebook\.com|google\.com|googleusercontent\.com)(\/|$)/;
function configureSession(ses,accountId){
 ses.setUserAgent(chromeUA());
 ses.setPermissionRequestHandler((wc,permission,cb)=>{const url=wc.getURL();
  cb(OK_ORIGIN.test(url)&&['notifications','media','geolocation','clipboard-sanitized-write'].includes(permission));});
 if(ses.__hooked)return; ses.__hooked=true;
 ses.on('will-download',(ev,item)=>{
  const target=dialog.showSaveDialogSync({defaultPath:path.join(app.getPath('downloads'),item.getFilename())});
  if(!target){item.cancel();return;} item.setSavePath(target);
  item.once('done',(e,state)=>{ST.downloads.unshift({name:path.basename(target),accountId:accountId||'',ts:Date.now(),size:item.getTotalBytes()||0,state});saveState();});});
}
// Probe token: deep=true membuka Settings -> General -> Usage karena
// angka token tidak tampil di halaman chat (penyebab "belum terbaca").
const probeJs=deep=>`(async function(){
  var DEEP = __DEEP__;
  function sleep(ms){return new Promise(function(r){setTimeout(r,ms);});}
  function txt(el){return ((el&&(el.innerText||el.textContent))||'').trim();}
  var monthMap={jan:0,januari:0,january:0,feb:1,februari:1,february:1,mar:2,maret:2,march:2,apr:3,april:3,mei:4,may:4,jun:5,juni:5,june:5,jul:6,juli:6,july:6,agu:7,ags:7,agustus:7,aug:7,august:7,sep:8,september:8,okt:9,oktober:9,oct:9,october:9,nov:10,november:10,des:11,desember:11,dec:11,december:11};
  var dayMap={sun:0,sunday:0,minggu:0,mon:1,monday:1,senin:1,tue:2,tues:2,tuesday:2,selasa:2,wed:3,wednesday:3,rabu:3,thu:4,thur:4,thurs:4,thursday:4,kamis:4,fri:5,friday:5,jumat:5,sat:6,saturday:6,sabtu:6};
  function resetEpoch(text){
    var now=new Date(),low=text.toLowerCase(),m;
    var timeM=low.match(/(\d{1,2})[:.](\d{2})\s*(am|pm|wib|wita|wit)?/);
    var hh=timeM?parseInt(timeM[1],10):0,mm=timeM?parseInt(timeM[2],10):0;
    if(timeM&&timeM[3]==='pm'&&hh<12)hh+=12;
    if(timeM&&timeM[3]==='am'&&hh===12)hh=0;
    function mk(y,mo,d){var dt=new Date(y||now.getFullYear(),mo,d,hh,mm,0,0);
      if(!y&&dt.getTime()<now.getTime()-86400000)dt.setFullYear(now.getFullYear()+1);
      return dt.getTime();}
    if(m=low.match(/(20\d{2})-(\d{1,2})-(\d{1,2})/))return mk(+m[1],+m[2]-1,+m[3]);
    if((m=low.match(/(\d{1,2})\s+([a-z]+)\s+(20\d{2})/))&&monthMap[m[2]]!=null)return mk(+m[3],monthMap[m[2]],+m[1]);
    if((m=low.match(/([a-z]+)\s+(\d{1,2})(?:st|nd|rd|th)?,?\s+(20\d{2})/))&&monthMap[m[1]]!=null)return mk(+m[3],monthMap[m[1]],+m[2]);
    if((m=low.match(/(\d{1,2})\s+([a-z]+)(?!\s+20\d{2})/))&&monthMap[m[2]]!=null)return mk(0,monthMap[m[2]],+m[1]);
    if((m=low.match(/([a-z]+)\s+(\d{1,2})(?:st|nd|rd|th)?(?!\s*,?\s*20\d{2})/))&&monthMap[m[1]]!=null)return mk(0,monthMap[m[1]],+m[2]);
    if(m=low.match(/(\d{1,2})[\/](\d{1,2})(?:[\/](20\d{2}))?/))return mk(m[3]?+m[3]:0,+m[2]-1,+m[1]);
    var dm=low.match(/\b(sun|mon|tue|tues|wed|thu|thur|thurs|fri|sat|sunday|monday|tuesday|wednesday|thursday|friday|saturday|minggu|senin|selasa|rabu|kamis|jumat|sabtu)\b/);
    if(dm&&dayMap[dm[1]]!=null){var dt2=new Date(now.getFullYear(),now.getMonth(),now.getDate(),hh,mm,0,0);
      var add=(dayMap[dm[1]]-now.getDay()+7)%7;
      if(add===0&&dt2.getTime()<=now.getTime())add=7;
      dt2.setDate(dt2.getDate()+add);return dt2.getTime();}
    if((m=low.match(/(?:in|dalam)\s+(\d+)\s*(days?|hari)/))||(m=low.match(/(\d+)\s*(days?|hari)\s*(?:left|lagi|remaining)/)))
      return now.getTime()+parseInt(m[1],10)*86400000;
    if((m=low.match(/(?:in|dalam)\s+(\d+)\s*(hours?|jam)/))||(m=low.match(/(\d+)\s*(hours?|jam)\s*(?:left|lagi|remaining)/)))
      return now.getTime()+parseInt(m[1],10)*3600000;
    if(/tomorrow|besok/.test(low))return new Date(now.getFullYear(),now.getMonth(),now.getDate()+1,hh,mm).getTime();
    return null;}
  function pctIn(ctx){
    var re=/(\d{1,3}(?:[.,]\d+)?)\s*%/g,m,best=null;
    while((m=re.exec(ctx))!==null){
      var v=parseFloat(m[1].replace(',','.'));
      if(v<0||v>100)continue;
      var around=ctx.slice(Math.max(0,m.index-40),m.index+m[0].length+40).toLowerCase();
      var used=v;
      if(/remaining|sisa|left|tersisa/.test(around)&&!/used|terpakai|pemakaian/.test(around))used=100-v;
      if(best==null)best=Math.round(used*10)/10;
    }
    return best;}
  function parseUsage(text){
    var out={weeklyPct:null,weeklyText:'',redeemPct:null,redeemText:'',
      weeklyResetText:'',weeklyResetAt:null};
    if(!text)return out;
    var lines=text.split('\n').map(function(s){return s.trim();})
      .filter(function(s){return s.length>0;});
    function ctx(i){return lines.slice(Math.max(0,i-1),Math.min(lines.length,i+3)).join(' ');}
    var weeklyRe=/weekly\s*limit|batas\s*mingguan|token\s*mingguan|weekly|mingguan/i;
    var redeemRe=/additional\s*tokens?|token\s*tambahan|redeem|bonus|kredit|credit|top[\s-]?up/i;
    var i,c;
    for(i=0;i<lines.length&&out.weeklyPct==null;i++){
      if(!weeklyRe.test(lines[i]))continue;
      c=ctx(i);var v=pctIn(c);
      if(v!=null){out.weeklyPct=v;out.weeklyText=c.replace(/\s+/g,' ').slice(0,160);}}
    for(i=0;i<lines.length&&out.redeemPct==null;i++){
      if(!redeemRe.test(lines[i]))continue;
      c=ctx(i);var v2=pctIn(c);
      if(v2!=null){out.redeemPct=v2;out.redeemText=c.replace(/\s+/g,' ').slice(0,160);}
      else if(!out.redeemText&&/\d/.test(c)&&!/redeem\s*(invite|code)|kode/i.test(c))
        out.redeemText=c.replace(/\s+/g,' ').slice(0,160);}
    for(i=0;i<lines.length;i++){
      c=ctx(i);
      if(!/resets?\b|renews?\b|renewal|refresh(?:es)?\b|diperbarui|mulai lagi/i.test(c))continue;
      if(!/weekly|mingguan|limit|token|usage|kuota|quota/i.test(c))continue;
      out.weeklyResetText=c.replace(/\s+/g,' ').slice(0,180);
      out.weeklyResetAt=resetEpoch(c);
      if(out.weeklyResetAt!=null)break;}
    return out;}
  function parseBars(){
    var out={weeklyPct:null,redeemPct:null};
    try{
      var bars=document.querySelectorAll('[role="progressbar"]');
      for(var i=0;i<bars.length;i++){
        var now=bars[i].getAttribute('aria-valuenow');
        if(now==null)continue;
        var v=parseFloat(now);if(isNaN(v)||v<0||v>100)continue;
        var el=bars[i],label='';
        for(var up=0;up<5&&el;up++){label=txt(el);if(label.length>12)break;el=el.parentElement;}
        if(out.weeklyPct==null&&/weekly|mingguan/i.test(label))out.weeklyPct=v;
        else if(out.redeemPct==null&&/additional|tambahan|redeem|bonus|credit|kredit/i.test(label))out.redeemPct=v;
      }
    }catch(e){}
    return out;}
  function merge(dst,src,prefer){
    ['weeklyPct','redeemPct','weeklyResetAt'].forEach(function(k){
      if(src[k]!=null&&(prefer||dst[k]==null))dst[k]=src[k];});
    ['weeklyText','redeemText','weeklyResetText'].forEach(function(k){
      if(src[k]&&(prefer||!dst[k]))dst[k]=src[k];});
    return dst;}
  function clickables(){
    return Array.prototype.slice.call(document.querySelectorAll(
      'button,a,[role="button"],[role="menuitem"],[role="tab"],[aria-label]'));}
  function labelOf(el){
    return ((el.getAttribute&&el.getAttribute('aria-label'))||txt(el)||
      (el.getAttribute&&el.getAttribute('title'))||'').trim();}
  function findClick(re,exactRe){
    var els=clickables(),fallback=null;
    for(var i=0;i<els.length;i++){
      var l=labelOf(els[i]);if(!l||l.length>60)continue;
      if(exactRe&&exactRe.test(l))return els[i];
      if(!fallback&&re.test(l))fallback=els[i];}
    return fallback;}
  function usageVisible(){
    var t=document.body?document.body.innerText:'';
    return /weekly\s*limit|batas\s*mingguan|additional\s*tokens?|token\s*tambahan/i.test(t);}
  var opened=false;
  async function openUsage(){
    if(usageVisible())return true;
    var settings=findClick(/settings|pengaturan/i,/^(settings|pengaturan)$/i);
    if(!settings){
      var menu=findClick(/^(menu|profile|profil|account|akun)$/i,null);
      if(menu){menu.click();opened=true;await sleep(900);
        settings=findClick(/settings|pengaturan/i,/^(settings|pengaturan)$/i);}}
    if(!settings)return false;
    settings.click();opened=true;
    for(var i=0;i<10;i++){
      await sleep(700);
      if(usageVisible())return true;
      var usage=findClick(/^usage$|^penggunaan$/i,/^(usage|penggunaan)$/i);
      if(usage){usage.click();continue;}
      var general=findClick(/^general$|^umum$/i,/^(general|umum)$/i);
      if(general)general.click();
    }
    return usageVisible();}
  function closeUsage(){
    if(!opened)return;
    try{
      var close=findClick(/^(close|tutup|done|selesai)$/i,/^(close|tutup)$/i);
      if(close)close.click();
      document.dispatchEvent(new KeyboardEvent('keydown',
        {key:'Escape',code:'Escape',keyCode:27,bubbles:true}));
    }catch(e){}}
  try{
    var url=location.href;
    var bodyText=(document.body?document.body.innerText:'')||'';
    var composer=document.querySelector('textarea,[contenteditable="true"],div[role="textbox"]');
    var onLogin=/login|sign-?in|auth/i.test(url);
    var loginBtn=false;
    var btns=Array.prototype.slice.call(document.querySelectorAll('button,a'));
    btns.forEach(function(b){var t=(b.innerText||b.getAttribute('aria-label')||'').trim().toLowerCase();
      if(t==='sign in'||t==='log in'||t==='masuk'||t==='login')loginBtn=true;});
    var loggedIn=null;
    if(onLogin)loggedIn=false;
    else if(composer)loggedIn=true;
    else if(loginBtn)loggedIn=false;
    var avatar='';
    // Avatar agen: cari img avatar/profil di header/nav/aside, srcset,
    // background-image; simpan sebagai data URL lokal bila canvas mengizinkan.
    var cand=[];
    Array.prototype.slice.call(document.querySelectorAll('img')).forEach(function(im){
      var r=im.getBoundingClientRect();
      var hint=((im.alt||'')+' '+(im.className||'')+' '+(im.src||'')+' '+
        ((im.closest&&im.closest('header,nav,aside,[role="banner"],[role="navigation"]'))?'chrome':'')).toLowerCase();
      var src=im.currentSrc||im.src||'';
      if(!src&&im.srcset)src=im.srcset.split(',')[0].trim().split(' ')[0];
      if(!/^(https?:|data:image)/.test(src))return;
      if(/logo|icon|favicon|sprite|emoji/.test(hint)&&!/avatar|profile/.test(hint))return;
      var score=0;
      if(/avatar|profile|user|account|agen|agent/.test(hint))score+=5;
      if(/chrome/.test(hint))score+=3;
      if(r.width>=16&&r.width<=96&&Math.abs(r.width-r.height)<10)score+=3;
      if(r.top<220)score+=2;
      if(score>=5)cand.push({src:src,score:score,im:im});});
    cand.sort(function(a,b){return b.score-a.score;});
    if(cand.length){avatar=cand[0].src;
      try{var im0=cand[0].im;
        if(im0.naturalWidth>0){var cv=document.createElement('canvas');
          cv.width=cv.height=96;var cx=cv.getContext('2d');
          var mm=Math.min(im0.naturalWidth,im0.naturalHeight);
          cx.drawImage(im0,(im0.naturalWidth-mm)/2,(im0.naturalHeight-mm)/2,mm,mm,0,0,96,96);
          var du=cv.toDataURL('image/jpeg',0.85);
          if(du&&du.length<120000)avatar=du;}}catch(e){}}
    if(!avatar){var els=Array.prototype.slice.call(
      document.querySelectorAll('header *,nav *,aside *'));
      for(var k=0;k<els.length&&!avatar;k++){var el=els[k];
        var bg='';try{bg=getComputedStyle(el).backgroundImage||'';}catch(e){}
        var mm2=/url\(["']?(https?:[^"')]+)["']?\)/.exec(bg);
        var rr=el.getBoundingClientRect();
        if(mm2&&rr.width>=16&&rr.width<=96&&Math.abs(rr.width-rr.height)<10)
          avatar=mm2[1];}}
    var usage=parseUsage(bodyText);
    merge(usage,parseBars(),false);
    // Angka token TIDAK tampil di halaman chat; sumbernya dialog
    // Settings -> General -> Usage. Probe eksplisit (tombol Probe token
    // semua) membuka dialog itu, membaca, lalu menutupnya lagi.
    // Probe rutin hanya membaca halaman apa adanya (tidak mengklik).
    if(DEEP&&loggedIn!==false&&(usage.weeklyPct==null||usage.redeemPct==null||!usage.weeklyResetText)){
      var ok=false;
      try{ok=await openUsage();}catch(e){}
      if(ok){
        for(var w=0;w<8;w++){
          var dlg=document.querySelector('[role="dialog"]');
          var dlgText=dlg?txt(dlg):(document.body?document.body.innerText:'');
          var du=parseUsage(dlgText);
          merge(du,parseBars(),false);
          if(du.weeklyPct!=null||du.redeemPct!=null||du.redeemText){
            merge(usage,du,true);break;}
          await sleep(700);
        }
      }
      closeUsage();
    }
    var quotaPct=usage.weeklyPct;
    var quotaText=usage.weeklyText||'belum terbaca';
    var plan='';
    var shortEls=Array.prototype.slice.call(document.querySelectorAll('span,div,p'));
    for(var p=0;p<shortEls.length&&!plan;p++){var t2=(shortEls[p].innerText||'').trim();
      if(t2.length<=24&&/^(free|pro|plus|team|enterprise|gratis)$/i.test(t2))plan=t2;}
    var decisions=[];
    var seen={};
    btns.forEach(function(b){var t=(b.innerText||'').trim().toLowerCase();
      if(/^(allow|izinkan|approve|setujui|deny|tolak|reject|decline)/.test(t)){
        var card=b;
        for(var up=0;up<5&&card.parentElement;up++){card=card.parentElement;
          var ct=(card.innerText||'').trim();
          if(ct.length>20&&ct.length<=600)break;}
        var text=((card.innerText||'').trim().replace(/\s+/g,' ')).slice(0,400);
        if(text&&!seen[text]){seen[text]=1;decisions.push({text:text});}}});
    var result=JSON.stringify({loggedIn:loggedIn,quotaPct:quotaPct,quotaText:quotaText,
      weeklyPct:usage.weeklyPct,weeklyText:usage.weeklyText,
      redeemPct:usage.redeemPct,redeemText:usage.redeemText,
      weeklyResetText:usage.weeklyResetText,weeklyResetAt:usage.weeklyResetAt,
      avatar:avatar,plan:plan,url:url,decisions:decisions});
    try{if(window.AndroidAccount&&AndroidAccount.onProbeResult)
      AndroidAccount.onProbeResult(result);}catch(e){}
    return result;
  }catch(e){
    var err=JSON.stringify({error:String(e)});
    try{if(window.AndroidAccount&&AndroidAccount.onProbeResult)
      AndroidAccount.onProbeResult(err);}catch(e2){}
    return err;}
})()`.replace("__DEEP__",deep?"true":"false");
async function probe(id,win,deep){try{const raw=await win.webContents.executeJavaScript(probeJs(!!deep));
 const r=typeof raw==="string"?JSON.parse(raw):raw; if(!r||r.error)return;
 const old=ST.probes[id]||{};
 const keep=(nv,ov)=>nv!=null&&nv!==""?nv:(ov!=null?ov:null);
 ST.probes[id]={loggedIn:r.loggedIn,quotaPct:keep(r.quotaPct,old.quotaPct),quotaText:keep(r.quotaText,old.quotaText)||"belum terbaca",weeklyPct:keep(r.weeklyPct,old.weeklyPct),weeklyText:keep(r.weeklyText,old.weeklyText)||"",redeemPct:keep(r.redeemPct,old.redeemPct),redeemText:keep(r.redeemText,old.redeemText)||"",weeklyResetText:keep(r.weeklyResetText,old.weeklyResetText)||"",weeklyResetAt:keep(r.weeklyResetAt,old.weeklyResetAt),avatar:keep(r.avatar,old.avatar)||"",plan:keep(r.plan,old.plan)||"",ts:Date.now()};
 (r.decisions||[]).forEach(d=>{const txt=typeof d==="string"?d:d.text;if(!txt)return;const did=id+"-"+txt;if(!ST.decisions.find(x=>x.id===did))
  ST.decisions.unshift({id:did,accountId:id,text:txt,ts:Date.now(),status:"menunggu"});});
 saveState();}catch(e){}}
function errorPage(win,url){win.loadURL('data:text/html;charset=utf-8,'+encodeURIComponent('<meta charset=utf-8><body style="font-family:sans-serif;padding:2em"><h2>Gagal memuat / Failed</h2><p><a href="'+url+'">Coba lagi / Retry</a></p></body>'));}
function applyRoute(ses,id){const g=ST.vpnGlobal||{};
 if(g.on&&g.proxy)ses.setProxy({proxyRules:g.proxy}).catch(()=>{});
 else if(id&&ST.proxies[id])ses.setProxy({proxyRules:ST.proxies[id]}).catch(()=>{});
 else ses.setProxy({mode:'direct'}).catch(()=>{});}
function applyGlobalProxy(){applyRoute(session.defaultSession);
 const ids=new Set([...Object.keys(ST.proxies||{}),...accountWindows.keys()]);
 ids.forEach(id=>applyRoute(session.fromPartition('persist:'+id),id));
 ST.vpn=ST.vpnGlobal.on?{state:'menyala',detail:'Proxy global seluruh aplikasi: '+ST.vpnGlobal.proxy}
  :{state:'mati',detail:'Rute langsung (proxy per akun tetap berlaku bila diisi).'};saveState();}
function openAccount(accountId,url,opts={}){
 let id=String(accountId||'utama').replace(/[^A-Za-z0-9_-]/g,'-'); if(!id.startsWith('akun-'))id='akun-'+id;
 const ex=accountWindows.get(id); if(ex&&!ex.isDestroyed()){if(!opts.probeOnly){ex.show();ex.focus();}probe(id,ex);return ex;}
 const ses=session.fromPartition('persist:'+id); configureSession(ses,id);
 applyRoute(ses,id);
 const win=new BrowserWindow({width:1100,height:800,show:!opts.probeOnly,title:'Muse Team — '+id,
  webPreferences:{session:ses,contextIsolation:true,nodeIntegration:false,sandbox:true}});
 accountWindows.set(id,win); win.on('closed',()=>accountWindows.delete(id));
 win.webContents.on('did-finish-load',()=>{win.webContents.executeJavaScript(`(()=>{if(document.getElementById('mt-bar'))return;const b=document.createElement('div');b.id='mt-bar';b.style.cssText='position:fixed;top:6px;right:6px;z-index:99999;display:flex;gap:6px';b.innerHTML='<button title="Beranda Muse Team" style="width:34px;height:34px;border-radius:50%;border:1px solid #ccc;background:#fff;cursor:pointer">⌂</button><button title="Refresh" style="width:34px;height:34px;border-radius:50%;border:1px solid #ccc;background:#fff;cursor:pointer">⟳</button>';b.children[0].onclick=()=>window.close();b.children[1].onclick=()=>location.reload();document.body.appendChild(b)})()`).catch(()=>{});setTimeout(()=>probe(id,win),1500);});
 win.webContents.on('did-fail-load',(_e,c,_d,u,main)=>{if(main&&c!==-3)errorPage(win,u||url);});
 attachOpen(win,id); win.loadURL(url||'https://muse.ai').catch(()=>errorPage(win,url||'https://muse.ai'));
 return win;}
function openPopup(id,url){const ses=session.fromPartition('persist:'+id);configureSession(ses,id);
 const p=new BrowserWindow({width:900,height:760,title:'Masuk / Sign in — '+id,
  webPreferences:{session:ses,contextIsolation:true,nodeIntegration:false,sandbox:true}});
 attachOpen(p,id);p.loadURL(url).catch(()=>errorPage(p,url));return p;}
function guardNav(win){const check=(e,url)=>{if(url.startsWith('about:')||url.startsWith('blob:')||url.startsWith('data:'))return;
  if(!OK_ORIGIN.test(url)){e.preventDefault();if(/^https?:\/\//.test(url))shell.openExternal(url);}};
 win.webContents.on('will-navigate',check);win.webContents.on('will-redirect',check);}
function attachOpen(win,accountId){if(accountId)guardNav(win);
 win.webContents.setWindowOpenHandler(({url,frameName})=>{
 if(/^https:\/\/muse\.ai(\/|$)/.test(url)&&!accountId){const frag=url.split('#')[1]||'';
  openAccount(frameName&&frameName!=='_blank'?frameName:(frag.startsWith('akun-')?frag:'akun-utama'),url.split('#')[0]);}
 else if(accountId&&OK_ORIGIN.test(url))openPopup(accountId,url);
 else if(/^https?:\/\//.test(url))shell.openExternal(url);
 return{action:'deny'};});}
const SEND_JS=text=>`(()=>{const el=document.querySelector('[contenteditable="true"],textarea');if(!el)return 'no-composer';
 el.focus();document.execCommand('insertText',false,${JSON.stringify(text)});
 if(el.tagName==='TEXTAREA'){el.value=${JSON.stringify(text)};el.dispatchEvent(new Event('input',{bubbles:true}));}
 const btn=[...document.querySelectorAll('button')].find(b=>/kirim|send/i.test(b.getAttribute('aria-label')||b.innerText));
 if(btn){btn.click();return 'clicked';}el.dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',bubbles:true}));return 'enter';})()`;
async function processQueue(item){item.status='mengirim';saveState();
 const win=openAccount(item.accountId); await new Promise(r=>setTimeout(r,2500));
 try{const r=await win.webContents.executeJavaScript(SEND_JS(item.text));
  await new Promise(r=>setTimeout(r,3000));
  const seen=await win.webContents.executeJavaScript('document.body.innerText.includes('+JSON.stringify(item.text.slice(0,60))+')');
  item.status=seen?'terkirim-terverifikasi':'gagal: tidak terverifikasi ('+r+')';
 }catch(e){item.status='gagal: '+e.message;} item.ts=Date.now();saveState();probe(item.accountId,win);}
function notify(title,body){if(Notification.isSupported())new Notification({title,body}).show();}
async function checkIp(){try{const r=await session.defaultSession.fetch('https://api.ipify.org?format=json');
  const ip=(await r.json()).ip;if(!ip)return;
  if(ST.vpnGlobal&&ST.vpnGlobal.on)ST.ip.after=ip;else ST.ip.before=ip;
  ST.ip.ts=Date.now();saveState();}catch(e){}}
const timers={};
function armSchedule(id){const s=ST.schedules[id];if(!s)return;clearTimeout(timers[id]);
 timers[id]=setTimeout(()=>{ST.queue.unshift({id,accountId:s.accountId,text:s.text,kind:'schedule',status:'menunggu-konfirmasi',ts:Date.now()});
  delete ST.schedules[id];saveState();notify('Jadwal jatuh tempo','Pesan '+s.accountId+' menunggu konfirmasi kirim.');},
  Math.max(0,s.epochMs-Date.now()));}
async function probeTokens(ids){
 if(ST.tokenProbe&&ST.tokenProbe.running)return 'berjalan';
 const canon=[...new Set((ids||[]).map(x=>{let id=String(x||'').replace(/[^A-Za-z0-9_-]/g,'-');
  return id.startsWith('akun-')?id:'akun-'+id;}))].filter(Boolean);
 if(!canon.length)return 'kosong';
 const startedAt=Date.now();
 try{
  for(let i=0;i<canon.length;i++){
   const id=canon[i];
   ST.tokenProbe={running:true,current:id,done:i,total:canon.length,startedAt,finishedAt:0};
   saveState();
   // Satu panel pada satu waktu; panel baru dibuka tersembunyi agar
   // tidak mengganggu, sesi partition tetap sama dengan panel manual.
   const win=openAccount(id,null,{probeOnly:true});
   await new Promise(r=>setTimeout(r,3500));
   if(win&&!win.isDestroyed())await probe(id,win,true);
   await new Promise(r=>setTimeout(r,700));
  }
 }finally{
  ST.tokenProbe={running:false,current:'',done:canon.length,total:canon.length,
   startedAt,finishedAt:Date.now()};
  saveState();
 }
 return 'ok';}

const SESSION_DOMAINS=['muse.ai','meta.com','facebook.com','google.com','googleusercontent.com'];
const canonId=x=>{let id=String(x||'').replace(/[^A-Za-z0-9_-]/g,'-');return id.startsWith('akun-')?id:'akun-'+id;};
async function collectSessions(ids){
 const out=[];
 for(const raw of [...new Set(ids||[])]){
  const id=canonId(raw),ses=session.fromPartition('persist:'+id);
  configureSession(ses,id);
  let all=[];try{all=await ses.cookies.get({});}catch(e){}
  const cookies=all.filter(c=>{const d=String(c.domain||'').replace(/^\./,'').toLowerCase();
   return SESSION_DOMAINS.some(x=>d===x||d.endsWith('.'+x));})
   .map(c=>({name:c.name,value:c.value,domain:String(c.domain||'').replace(/^\./,''),
    path:c.path||'/',secure:!!c.secure,httpOnly:!!c.httpOnly,
    expirationDate:c.expirationDate||null,sameSite:c.sameSite||null}));
  out.push({accountId:id,cookies});
 }
 return out;}
async function restoreSessions(sessions){
 let restored=0;
 for(const item of sessions||[]){
  const id=canonId(item.accountId),ses=session.fromPartition('persist:'+id);
  configureSession(ses,id);let ok=false;
  for(const c of item.cookies||[]){
   const domain=String(c.domain||'').replace(/^\./,'').toLowerCase();
   if(!SESSION_DOMAINS.some(x=>domain===x||domain.endsWith('.'+x)))continue;
   if(!c.name||!c.value)continue;
   try{await ses.cookies.set({url:'https://'+domain+(c.path||'/'),name:c.name,
    value:c.value,domain:'.'+domain,path:c.path||'/',secure:true,
    httpOnly:!!c.httpOnly,
    expirationDate:c.expirationDate||Math.floor(Date.now()/1000)+31536000,
    sameSite:c.sameSite||undefined});ok=true;}catch(e){}
  }
  try{await ses.cookies.flushStore();}catch(e){}
  if(ok)restored++;
 }
 return{restored};}

function ipc(){const h=(ch,fn)=>ipcMain.on('team:'+ch,(e,...a)=>{e.returnValue=fn(...a);});
 h('state',()=>JSON.stringify(ST));
 ipcMain.handle('team:collectSessions',async(_e,j)=>{let ids=[];try{ids=JSON.parse(j)}catch(e){}return collectSessions(ids);});
 ipcMain.handle('team:restoreSessions',async(_e,j)=>{let v=[];try{v=JSON.parse(j)}catch(e){}return restoreSessions(v);});
 h('probeTokens',j=>{let ids=[];try{ids=JSON.parse(j)}catch(e){} probeTokens(ids);return 'ok';});
 h('wakeAll',j=>{let ids=[];try{ids=JSON.parse(j)}catch(e){}
  ids.forEach((id,i)=>setTimeout(()=>{openAccount(id);notify('Bangunkan akun',id);},i*1500));return 'ok';});
 h('enqueue',(a,t,k)=>{const item={id:'q'+Date.now(),accountId:a,text:t,kind:k||'broadcast',status:'antre',ts:Date.now()};
  ST.queue.unshift(item);saveState();processQueue(item);return item.id;});
 h('schedule',(id,epochMs,a,t)=>{ST.schedules[id]={epochMs,accountId:a,text:t};saveState();armSchedule(id);return 'ok';});
 h('cancelSchedule',id=>{clearTimeout(timers[id]);delete ST.schedules[id];saveState();return 'ok';});
 h('decide',(id,choice)=>{const d=ST.decisions.find(x=>x.id===id);if(!d)return 'tidak-ada';
  d.status=choice;saveState();const win=openAccount(d.accountId);
  setTimeout(()=>win.webContents.executeJavaScript(`(()=>{const b=[...document.querySelectorAll('button')].find(x=>x.innerText.trim()===${'JSON.stringify(d.text)'});if(b)b.click();})()`).catch(()=>{}),2000);
  return 'ok';});
 h('startVpn',()=>{if(ST.vpnGlobal&&ST.vpnGlobal.proxy){ST.vpnGlobal.on=true;applyGlobalProxy();return ST.vpn.state;}
  ST.vpn={state:'tidak-didukung',detail:'Tunnel WireGuard/OpenVPN tidak dibundel di Electron; isi proxy global untuk VPN satu tombol seluruh aplikasi, atau gunakan VPN sistem. Android mendukung WireGuard.'};saveState();return ST.vpn.state;});
 h('globalProxy',p=>{ST.vpnGlobal={on:!!p,proxy:p||''};applyGlobalProxy();return ST.vpn.state;});
 h('stopVpn',()=>{ST.vpnGlobal={on:false,proxy:(ST.vpnGlobal||{}).proxy||''};applyGlobalProxy();return 'ok';});
 h('checkIp',()=>{checkIp();return 'ok';});
 h('proxy',(a,p)=>{if(p)ST.proxies[a]=p;else delete ST.proxies[a];saveState();
  applyRoute(session.fromPartition('persist:'+a),a);return 'ok';});
}
function menu(){const mac=process.platform==='darwin';
 Menu.setApplicationMenu(Menu.buildFromTemplate([...(mac?[{role:'appMenu'}]:[]),
 {label:'File',submenu:[mac?{role:'close'}:{role:'quit'}]},{role:'editMenu'},{role:'viewMenu'},{role:'windowMenu'},
 {label:'Help',submenu:[{label:'GitHub',click:()=>shell.openExternal('https://github.com/looperid/muse-team-hub')},
 {label:'Tentang / About v0.5.8',enabled:false}]}]));}
function createMain(){mainWin=new BrowserWindow({width:1200,height:850,title:'Muse Team Hub',
 webPreferences:{preload:path.join(__dirname,'preload.js'),contextIsolation:true,nodeIntegration:false,sandbox:true}});
 attachOpen(mainWin);mainWin.loadFile(path.join(__dirname,'web','index.html'));}
app.whenReady().then(()=>{loadState();configureSession(session.defaultSession);if(ST.vpnGlobal&&ST.vpnGlobal.on)applyGlobalProxy();ipc();menu();createMain();
 Object.keys(ST.schedules).forEach(armSchedule);
 app.on('activate',()=>{if(BrowserWindow.getAllWindows().length===0)createMain();});});
app.on('window-all-closed',()=>{if(process.platform!=='darwin')app.quit();});
module.exports={openAccount};
