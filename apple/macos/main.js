// Muse Team Hub Electron v0.6.8 — orisinal Nova-Winova.
// v0.6.8: radar/hub/bulk, room notify/skenario/quote, changelog/tour,
// diagnostik teredaksi, cek update GitHub berchecksum. Auto-approve ditolak.
// v0.6.7: panel akun (ke-13+) tidak lagi terlempar ke browser luar.
// Navigasi/window.open domain tepercaya (muse.ai, meta.com, meta.ai,
// facebook.com, fb.com, instagram.com, google.com,
// googleusercontent.com, googleapis.com, gstatic.com + subdomain)
// tetap INTERNAL: dari Beranda membuka tab akun, dari tab akun
// muse.ai dimuat di tab akun yang sama dan login OAuth
// (meta/facebook/google) di popup internal sesi akun yang sama.
// Hanya domain tak tepercaya yang dibuka di browser luar. Izin
// perangkat (media/notifikasi) tetap daftar sempit OK_ORIGIN.
// v0.6.5: akun >12 sampai 20+ (tab tanpa batas jumlah): pool 12 yang
// menutup tab dihapus, diganti tab LAZY/hibernasi — tab tetap ada di
// strip, hanya maks LIVE_BUDGET view renderer hidup sekaligus (aktif +
// terbaru); tab tidur (💤) dibuat lagi dari session partition yang sama
// saat diklik, sesi login tidak berubah. Wake/probe semua akun berjalan
// berurutan satu-satu lalu menidurkan tabnya, bukan 20 renderer hidup.
// v0.6.4: kegagalan muat tab akun TIDAK menimpa UI Beranda/tab bar;
// halaman error berkode hanya di tab akun/popup, UI internal dipulihkan
// dari berkas lokal (klik Beranda juga memulihkan UI yang tertimpa).
// Panel akun session partition persisten; probe/antrean/jadwal/keputusan
// hanya berjalan atas tindakan pengguna di UI (kirim selalu konfirmasi UI).
// v0.6.0 (tab): akun tampil sebagai TAB di jendela utama (WebContentsView:
// tab bar di atas, view aktif di bawahnya), bukan BrowserWindow terpisah.
// Session partition persist:akun-<id> tidak berubah, sesi login tetap.
// Popup login OAuth tetap window terpisah (kebutuhan alur OAuth).
const {app,BrowserWindow,WebContentsView,Menu,session,shell,dialog,ipcMain,Notification,clipboard}=require('electron');
const path=require('path'),fs=require('fs'),https=require('https'),crypto=require('crypto');
const accountTabs=new Map(); // id -> {view|null,title,lastUsed,url,recovery}
const LIVE_BUDGET=4; // maks view renderer hidup; jumlah TAB tidak dibatasi
const orphanViews=new Set(); // view akun tertutup: tetap disembunyikan
let mainWin=null,homeView=null,tabBarView=null,activeTabId='home';
const TAB_H=44;
const wcOf=t=>t&&t.webContents?t.webContents:t;
const isGone=t=>{const wc=wcOf(t);return !wc||wc.isDestroyed();};
function prettyTabTitle(id,title){const num=String(id).replace(/^akun-/,'');
 const t=String(title||'').trim();
 if(!t||/^muse(\.ai)?$/i.test(t)||/^muse team/i.test(t))return 'Akun '+num;
 return t.length>42?t.slice(0,41)+'…':t;}
function tabsList(){const list=[{id:'home',title:'Beranda',active:activeTabId==='home',closable:false}];
 for(const [id,e] of accountTabs){const live=e.view&&!isGone(e.view);
  list.push({id,title:(e.name||e.title||prettyTabTitle(id))+(live?'':' 💤'),
   active:activeTabId===id,closable:true,sleeping:!live});}
 return list;}
function renderTabs(){if(tabBarView&&!isGone(tabBarView))
 tabBarView.webContents.send('team:tabs',JSON.stringify(tabsList()));}
/* v0.7.3: daftar akun terdaftar disinkronkan UI Beranda (localStorage)
   ke main. Sebelumnya syncAccountTabs hanya bridge Android, desktop
   tidak punya handler, jadi accountTabs kosong tiap aplikasi dibuka
   dan strip hanya Beranda; tab akun baru muncul sesudah panel dibuka
   sesi itu, dan render yang terlewat membuat Beranda tampak aktif
   padahal panel akun (mis. Arthur) yang terlihat. Sekarang semua akun
   terdaftar langsung jadi tab lazy/tidur bernama agen, registry
   dipersist di native-state, tab yang ditutup manual dihormati sampai
   panelnya dibuka lagi. */
function persistTabs(){ST.accountTabs=[...accountTabs].map(([id,e])=>({id,title:e.name||e.title||'',url:e.url||'https://muse.ai'}));saveState();}
function registerAccountTabs(list){const seen=new Set();
 for(const a of (Array.isArray(list)?list:[])){
  let id=String(a&&a.id||'').replace(/[^A-Za-z0-9_-]/g,'-');if(!id)continue;
  if(!id.startsWith('akun-'))id='akun-'+id;seen.add(id);
  if((ST.closedTabs||[]).includes(id)&&!accountTabs.has(id))continue;
  let e=accountTabs.get(id);
  if(!e){e={view:null,title:'',lastUsed:0,url:'https://muse.ai',recovery:null};accountTabs.set(id,e);}
  const name=String(a.name||'').trim();if(name){e.name=name;e.title=name;}}
 for(const id of [...accountTabs.keys()])
  if(!seen.has(id)&&id!==activeTabId){const e=accountTabs.get(id);accountTabs.delete(id);destroyView(e&&e.view);}
 persistTabs();renderTabs();return accountTabs.size;}
function layoutViews(){if(!mainWin||mainWin.isDestroyed())return;
 const b=mainWin.getContentBounds(),w=Math.max(0,b.width),h=Math.max(0,b.height);
 if(tabBarView)tabBarView.setBounds({x:0,y:0,width:w,height:Math.min(TAB_H,h)});
 const body={x:0,y:TAB_H,width:w,height:Math.max(0,h-TAB_H)};
 if(homeView)homeView.setBounds(body);
 for(const e of accountTabs.values())if(e.view&&!isGone(e.view))e.view.setBounds(body);}
function activeView(){return activeTabId==='home'?homeView
 :(accountTabs.get(activeTabId)||{}).view||homeView;}
function activeWc(){const v=activeView();return v&&!isGone(v)?v.webContents:null;}
function activateTab(id){if(id!=='home'&&!accountTabs.has(id))id='home';
 activeTabId=id;const e=accountTabs.get(id);if(e)e.lastUsed=Date.now();
 if(id==='home')ensureInternalUi();
 else if(e)ensureView(id); // tab tidur dibangunkan lazy saat diklik
 if(homeView)homeView.setVisible(id==='home');
 for(const [tid,te] of accountTabs)
  if(te.view&&!isGone(te.view))te.view.setVisible(tid===id);
 enforceLiveBudget(id);
 for(const v of orphanViews)try{v.setVisible(false);}catch(_){}
 layoutViews();renderTabs();
 const wc=activeWc();if(wc)try{wc.focus();}catch(_){}}
function destroyView(view){if(!view)return;
 try{view.setVisible(false);}catch(_){}
 orphanViews.add(view);setTimeout(()=>orphanViews.delete(view),10000);
 try{if(mainWin&&!mainWin.isDestroyed())mainWin.contentView.removeChildView(view);}catch(_){}
 const wc=view.webContents;
 if(wc&&!wc.isDestroyed())try{
  if(typeof wc.close==='function')wc.close();
  else if(typeof wc.destroy==='function')wc.destroy();}catch(_){}}
// Tutup tab: view dihancurkan, session partition persist tetap tersimpan
// (cookie/login tidak dihapus), tab dibuka lagi memakai sesi yang sama.
function closeTab(id){const e=accountTabs.get(id);if(!e)return 'tidak-ada';
 ST.closedTabs=[...new Set([...(ST.closedTabs||[]),id])];
 accountTabs.delete(id);destroyView(e.view);persistTabs();
 if(activeTabId===id)activateTab('home');else renderTabs();
 return 'ok';}
// Tab tidur: view renderer dihancurkan (memori bebas), tab + URL +
// session partition tetap; klik tab membangunkan lagi (ensureView).
function hibernateTab(id){const e=accountTabs.get(id);
 if(!e||id===activeTabId||!e.view||isGone(e.view))return false;
 try{const u=e.view.webContents.getURL();
  if(u&&OK_ORIGIN.test(u))e.url=u;}catch(_){}
 const v=e.view;e.view=null;e.recovery=null;destroyView(v);renderTabs();
 return true;}
function enforceLiveBudget(keepId){
 let live=[...accountTabs].filter(([,e])=>e.view&&!isGone(e.view));
 while(live.length>LIVE_BUDGET){
  const cand=live.filter(([id])=>id!==activeTabId&&id!==keepId)
   .sort((a,b)=>a[1].lastUsed-b[1].lastUsed)[0];
  if(!cand||!hibernateTab(cand[0]))break;
  live=[...accountTabs].filter(([,e])=>e.view&&!isGone(e.view));}}
/* v0.7.1 menu klik-kanan copy-paste: Electron tidak menyediakan menu
   konteks bawaan, jadi seleksi teks chat agen sebelumnya tidak punya
   jalur Copy/Paste selain shortcut keyboard. Menu mengikuti konteks:
   teks terseleksi, kolom edit, tautan, dan media. */
function attachContextMenu(target){
 const wc=wcOf(target);if(!wc||wc.__mtContextMenu)return;wc.__mtContextMenu=true;
 wc.on('context-menu',(_ev,params)=>{
  const f=params.editFlags||{};const items=[];
  if(params.isEditable){
   items.push({label:'Potong / Cut',accelerator:'CmdOrCtrl+X',enabled:!!f.canCut,click:()=>wc.cut()});
   items.push({label:'Salin / Copy',accelerator:'CmdOrCtrl+C',enabled:!!f.canCopy,click:()=>wc.copy()});
   items.push({label:'Tempel / Paste',accelerator:'CmdOrCtrl+V',enabled:!!f.canPaste,click:()=>wc.paste()});
   if(process.platform==='darwin')items.push({label:'Tempel & Samakan Gaya / Paste and Match Style',enabled:!!f.canPaste,click:()=>wc.pasteAndMatchStyle()});
   items.push({type:'separator'});
   items.push({label:'Pilih Semua / Select All',accelerator:'CmdOrCtrl+A',enabled:!!f.canSelectAll,click:()=>wc.selectAll()});
  }else if(params.selectionText){
   items.push({label:'Salin / Copy',accelerator:'CmdOrCtrl+C',enabled:!!f.canCopy,click:()=>wc.copy()});
   items.push({label:'Pilih Semua / Select All',accelerator:'CmdOrCtrl+A',enabled:!!f.canSelectAll,click:()=>wc.selectAll()});
  }
  if(params.linkURL){
   if(items.length)items.push({type:'separator'});
   items.push({label:'Salin Alamat Tautan / Copy Link Address',click:()=>clipboard.writeText(params.linkURL)});
  }
  if(params.srcURL&&(params.mediaType==='image'||params.mediaType==='video'||params.mediaType==='audio')){
   if(items.length)items.push({type:'separator'});
   items.push({label:'Salin Alamat Media / Copy Media Address',click:()=>clipboard.writeText(params.srcURL)});
   items.push({label:'Simpan Media / Save Media',click:()=>wc.downloadURL(params.srcURL)});
  }
  if(items.length)Menu.buildFromTemplate(items).popup();
 });}
// Buat view renderer tab bila belum hidup (lazy). Tab yang sudah hidup
// hanya dinavigasi bila URL spesifik diminta (akar muse.ai tidak
// menavigasi tab yang sedang membuka chat tertentu).
function ensureView(id,url){const e=accountTabs.get(id);if(!e)return null;
 if(e.view&&!isGone(e.view)){e.lastUsed=Date.now();
  if(url&&!/^https:\/\/muse\.ai\/?$/.test(url)&&e.view.webContents.getURL()!==url){
   e.url=url;
   e.view.webContents.loadURL(url).catch(err=>{if(e.recovery)e.recovery.fail(err,url);
    else errorPage(e.view,url,errDetail(err),id);});}
  return e.view;}
 e.view=null;e.recovery=null;
 if(url)e.url=url;
 const dest=e.url||'https://muse.ai';
 const ses=session.fromPartition('persist:'+id);configureSession(ses,id);
 applyRoute(ses,id);
 const view=new WebContentsView({webPreferences:{session:ses,preload:path.join(__dirname,'account-preload.js'),contextIsolation:true,nodeIntegration:false,sandbox:true,backgroundThrottling:true}});
 e.view=view;e.lastUsed=Date.now();
 try{mainWin.contentView.addChildView(view,1);}
 catch(_){mainWin.contentView.addChildView(view);}
 view.setVisible(activeTabId===id);layoutViews();
 view.webContents.on('page-title-updated',(_ev,title)=>{
  e.title=prettyTabTitle(id,title);renderTabs();});
 view.webContents.on('did-finish-load',()=>{try{const u=view.webContents.getURL();
   if(u&&OK_ORIGIN.test(u))e.url=u;}catch(_){}
  view.webContents.executeJavaScript(`(()=>{if(document.getElementById('mt-bar'))return;const b=document.createElement('div');b.id='mt-bar';b.style.cssText='position:fixed;top:6px;right:6px;z-index:99999;display:flex;gap:6px';b.innerHTML='<button title="Beranda Muse Team" style="width:34px;height:34px;border-radius:50%;border:1px solid #ccc;background:#fff;cursor:pointer">⌂</button><button title="Refresh" style="width:34px;height:34px;border-radius:50%;border:1px solid #ccc;background:#fff;cursor:pointer">⟳</button>';b.children[0].onclick=()=>window.open('https://muse.ai/#mt-beranda','mt-beranda');b.children[1].onclick=()=>location.reload();document.body.appendChild(b);if(!document.getElementById('mt-selection')){const st=document.createElement('style');st.id='mt-selection';st.textContent='body,main,article,p,li,pre,code,blockquote,td,th,[class*=\"message\"],[class*=\"markdown\"],[contenteditable]{-webkit-user-select:text!important;user-select:text!important;-webkit-touch-callout:default!important}button,[role=\"button\"],nav,header,footer{-webkit-user-select:none;user-select:none}';(document.head||document.documentElement).appendChild(st)}})()`).catch(()=>{});view.webContents.executeJavaScript(`(function(){if(window.__mtSelWatch)return;window.__mtSelWatch=1;
var st=document.createElement('style');st.id='mt-selection';
st.textContent='body,main,article,p,li,pre,code,blockquote,td,th,[class*="message"],[class*="markdown"],[contenteditable]{-webkit-user-select:text!important;user-select:text!important;-webkit-touch-callout:default!important}button,[role="button"],nav,header,footer{-webkit-user-select:none;user-select:none}html.mt-selecting [role="menu"],html.mt-selecting [role="dialog"],html.mt-selecting [data-radix-popper-content-wrapper]{visibility:hidden!important;pointer-events:none!important}';
(document.head||document.documentElement).appendChild(st);
function isPopup(el){try{if(!el||el.id==='mt-bar')return false;var t=(el.innerText||'').slice(0,400);if(!(/Reply/.test(t)&&/Copy/.test(t)))return false;var r=el.getBoundingClientRect();if(r.width<80||r.height<40||r.width>window.innerWidth*0.98)return false;var p=getComputedStyle(el).position;return p==='fixed'||p==='absolute';}catch(e){return false}}
function hide(){document.querySelectorAll('div,section').forEach(function(el){if(isPopup(el)&&el.dataset.mtHidden===undefined){el.dataset.mtHidden=el.style.visibility||'';el.style.setProperty('visibility','hidden','important');el.style.setProperty('pointer-events','none','important');}});}
function show(){document.querySelectorAll('[data-mt-hidden]').forEach(function(el){el.style.visibility=el.dataset.mtHidden;el.style.pointerEvents='';delete el.dataset.mtHidden;});}
function sync(){var s=window.getSelection();var a=!!(s&&!s.isCollapsed&&String(s).trim());document.documentElement.classList.toggle('mt-selecting',a);if(a)hide();else show();}
document.addEventListener('selectionchange',sync);
try{new MutationObserver(function(){if(document.documentElement.classList.contains('mt-selecting'))hide();}).observe(document.documentElement,{childList:true,subtree:true});}catch(e){}
})()`).catch(()=>{});
  view.webContents.executeJavaScript(`(function(){if(window.__mtDlHook||!window.mtDownload)return;window.__mtDlHook=1;
var blobs=new Map();
try{var oc=URL.createObjectURL.bind(URL);URL.createObjectURL=function(o){var u=oc(o);
 try{if(o&&typeof o.size==='number'){blobs.set(u,o);var total=0;blobs.forEach(function(b){total+=b.size||0;});
  while(blobs.size>24||total>268435456){var k=blobs.keys().next().value;if(k===u)break;total-=blobs.get(k).size||0;blobs.delete(k);}}}catch(_){}
 return u;};}catch(_){}
async function stream(blob,name,mime,src){
 var id='dl-'+Date.now()+'-'+Math.floor(Math.random()*1e9);
 try{var b=await mtDownload.begin(id,name||'unduhan',mime||blob.type||'',blob.size||0);
  if(!b||!b.ok)throw new Error((b&&b.detail)||'unduhan dibatalkan');
  /* v0.7.5 slice 256 KB + ack IPC tiap potongan (backpressure):
     blob video >50 MB tidak lagi diserahkan utuh ke download manager
     Chromium yang bisa mati saat URL di-revoke/memori renderer penuh. */
  for(var i=0;i<blob.size;i+=262144){
   var buf=await blob.slice(i,i+262144).arrayBuffer();
   var r=await mtDownload.chunk(id,buf);
   if(!r||!r.ok)throw new Error((r&&r.detail)||'potongan ditolak');}
  await mtDownload.finish(id,true,'');
 }catch(e){try{await mtDownload.finish(id,false,String(e&&e.message||e));}catch(_){}}
 finally{if(src)blobs.delete(src);}}
var clickAt=0;
document.addEventListener('click',function(e){
 var el=e.target&&e.target.closest?e.target.closest('button,a,[role=button]'):null;
 if(!el)return;var lab=((el.getAttribute&&((el.getAttribute('aria-label')||'')+' '+(el.getAttribute('title')||'')))||'')+' '+(el.innerText||'');
 if(/download|unduh/i.test(lab)){clickAt=Date.now();
  /* Jeda Save As: muse.ai mengambil/membuat blob utuh dulu sebelum
     anchor download lahir; tanpa umpan balik tampak macet. Tampilkan
     indikator menyiapkan seketika, dialog simpan menyusul saat blob siap. */
  try{mtDownload.prepare();}catch(_){}}},true);
async function go(url,name,mime){
 if(url.indexOf('blob:')===0&&blobs.has(url))return stream(blobs.get(url),name,mime,url);
 if(url.indexOf('blob:')===0||url.indexOf('data:')===0){
  try{var r=await fetch(url,{credentials:'include'});if(!r.ok)throw new Error('HTTP '+r.status);
   return stream(await r.blob(),name,mime||r.headers.get('content-type')||'',url);}
  catch(e){location.href=url;}}}
function isDl(a){return a&&a.href&&(a.hasAttribute('download')||a.href.indexOf('blob:')===0||a.href.indexOf('data:')===0);}
try{var orig=HTMLAnchorElement.prototype.click;HTMLAnchorElement.prototype.click=function(){
 if(isDl(this)){go(this.href,this.getAttribute('download')||'',this.type||'');return;}
 return orig.apply(this,arguments);};}catch(_){}
document.addEventListener('click',function(e){var a=e.target&&e.target.closest?e.target.closest('a[href]'):null;
 if(!isDl(a))return;e.preventDefault();e.stopPropagation();
 go(a.href,a.getAttribute('download')||'',a.type||'');},true);
})()`).catch(()=>{});view.webContents.executeJavaScript(`(function(){if(window.__mtUploadSplit)return;window.__mtUploadSplit=1;
var LIMIT=47185920;
function toast(msg){try{var b=document.getElementById('mt-upbar');
if(!b){b=document.createElement('div');b.id='mt-upbar';
b.style.cssText='position:fixed;left:12px;right:12px;bottom:84px;z-index:999999;background:#0f766e;color:#fff;padding:10px 14px;border-radius:12px;font:14px system-ui;box-shadow:0 4px 18px rgba(0,0,0,.35)';
document.body.appendChild(b);}
b.textContent=msg;b.style.display='block';
clearTimeout(b._t);b._t=setTimeout(function(){b.style.display='none';},20000);}catch(_){}}
document.addEventListener('change',function(e){
var inp=e.target;
if(!inp||inp.tagName!=='INPUT'||inp.type!=='file'||inp.dataset.mtSplit)return;
var files=[].slice.call(inp.files||[]);
if(!files.some(function(f){return f.size>LIMIT;}))return;
e.preventDefault();e.stopImmediatePropagation();
var dt=new DataTransfer();var made=0;
files.forEach(function(f){
 if(f.size<=LIMIT){dt.items.add(f);return;}
 var n=Math.ceil(f.size/LIMIT);
 for(var i=0;i<n;i++){
  var part=f.slice(i*LIMIT,(i+1)*LIMIT,'application/octet-stream');
  dt.items.add(new File([part],
   f.name+'.part'+String(i+1).padStart(3,'0')+'of'+String(n).padStart(3,'0'),
   {type:'application/octet-stream',lastModified:f.lastModified}));
  made++;toast('Menyiapkan unggahan besar: '+made+' bagian…');}
 var man='MUSE TEAM UPLOAD BESAR / LARGE UPLOAD\n'+
  'Berkas asli: '+f.name+'\nUkuran: '+f.size+' byte\nBagian: '+n+
  ' (maks 45 MiB per bagian, batas unggah muse.ai ±50 MB)\n'+
  'Gabung berurutan part001..part'+String(n).padStart(3,'0')+
  ' menjadi berkas asli, manifest ini dibuang.\n'+
  'Contoh: cat "'+f.name+'.part"* > "'+f.name+'"\n';
 dt.items.add(new File([man],f.name+'.manifest.txt',{type:'text/plain'}));
});
inp.multiple=true;inp.dataset.mtSplit='1';inp.files=dt.files;
toast('Mengunggah '+dt.files.length+' berkas bagian (tiap bagian <45 MiB)…');
inp.dispatchEvent(new Event('change',{bubbles:true}));
setTimeout(function(){delete inp.dataset.mtSplit;},1500);
},true);})()`).catch(()=>{});setTimeout(()=>probe(id,view),1500);});
 e.recovery=attachRendererRecovery(view,id,dest);
 attachContextMenu(view);attachOpen(view,id);
 view.webContents.loadURL(dest).catch(err=>e.recovery.fail(err,dest));
 enforceLiveBudget(id);renderTabs();
 return view;}
function cycleTab(dir){const ids=['home',...accountTabs.keys()];if(ids.length<2)return;
 let i=ids.indexOf(activeTabId);if(i<0)i=0;
 activateTab(ids[(i+dir+ids.length)%ids.length]);}
const TAB_BAR_HTML=`<!doctype html><html><head><meta charset="utf-8"><style>
html,body{margin:0;height:44px;overflow:hidden;font-family:system-ui,'Segoe UI',Roboto,sans-serif;background:#dff2ea}
#wrap{display:flex;align-items:stretch;height:44px;background:#dff2ea;border-bottom:1px solid #cfe7dc}
.nav{flex:none;width:26px;border:none;background:transparent;color:#0d9488;font-size:18px;cursor:pointer;padding:0}
.nav:disabled{opacity:.25;cursor:default}
#bar{flex:1;display:flex;gap:4px;padding:6px 8px 0;height:44px;box-sizing:border-box;overflow-x:auto;overflow-y:hidden;scrollbar-width:none;touch-action:pan-x;cursor:grab}
#bar.dragging{cursor:grabbing}
#bar::-webkit-scrollbar{display:none}
.tab{flex:0 0 auto;display:flex;align-items:center;gap:6px;padding:7px 10px;border:1px solid #cfe7dc;border-bottom:none;border-radius:10px 10px 0 0;background:#eef8f3;color:#5b7a72;cursor:pointer;font-size:13px;max-width:210px;white-space:nowrap;user-select:none}
.tab:hover{border-color:#0d9488}
.tab.active{background:#fff;color:#12312b;font-weight:700;box-shadow:inset 0 -3px 0 #0d9488}
.lab{overflow:hidden;text-overflow:ellipsis}
.x{border-radius:50%;width:18px;height:18px;line-height:16px;text-align:center;flex:none;font-weight:400}
.x:hover{background:#facc15;color:#422006}
@media (prefers-color-scheme:dark){html,body{background:#0e1a2e}
#wrap{background:#0e1a2e;border-color:#1e3350}
.tab{background:#12233c;border-color:#1e3350;color:#9db4c8}
.tab.active{background:#16283f;color:#e6f4ee}}
</style></head><body><div id="wrap"><button class="nav" id="prev" title="Geser tab ke kiri / Scroll tabs left">&#8249;</button><div id="bar"></div><button class="nav" id="next" title="Geser tab ke kanan / Scroll tabs right">&#8250;</button></div><script>
var bar=document.getElementById('bar'),prev=document.getElementById('prev'),next=document.getElementById('next');
var lastJson='',lastActive=null;
function navState(){var max=bar.scrollWidth-bar.clientWidth;
 prev.disabled=bar.scrollLeft<=2;next.disabled=bar.scrollLeft>=max-2;
 var show=max>4?'':'none';prev.style.display=show;next.style.display=show;}
prev.onclick=function(){bar.scrollBy({left:-260,behavior:'smooth'});};
next.onclick=function(){bar.scrollBy({left:260,behavior:'smooth'});};
bar.addEventListener('scroll',navState);
bar.addEventListener('wheel',function(e){if(Math.abs(e.deltaY)>Math.abs(e.deltaX)){bar.scrollLeft+=e.deltaY;e.preventDefault();}},{passive:false});
var drag=null,suppressClick=false;
bar.addEventListener('pointerdown',function(e){drag={x:e.clientX,left:bar.scrollLeft,moved:false};});
bar.addEventListener('pointermove',function(e){if(!drag)return;var dx=e.clientX-drag.x;
 if(Math.abs(dx)>6){drag.moved=true;bar.classList.add('dragging');bar.scrollLeft=drag.left-dx;}});
function endDrag(){if(drag&&drag.moved)suppressClick=true;drag=null;bar.classList.remove('dragging');
 setTimeout(function(){suppressClick=false;},0);}
bar.addEventListener('pointerup',endDrag);bar.addEventListener('pointercancel',endDrag);
bar.addEventListener('click',function(e){if(suppressClick){e.stopPropagation();e.preventDefault();}},true);
function render(json){if(json===lastJson)return;lastJson=json;
 var tabs;try{tabs=JSON.parse(json);}catch(e){return;}
 var keepLeft=bar.scrollLeft,activeId=null;
 tabs.forEach(function(t){if(t.active)activeId=t.id;});
 bar.innerHTML='';
 tabs.forEach(function(t){var el=document.createElement('div');
  el.className='tab'+(t.active?' active':'');el.title=t.title;
  var lab=document.createElement('span');lab.className='lab';
  lab.textContent=t.title;el.appendChild(lab);
  if(t.closable){var x=document.createElement('span');x.className='x';
   x.textContent='×';x.title='Tutup tab / Close tab';
   x.onclick=function(ev){ev.stopPropagation();
    if(window.teamNative)teamNative.tabClose(t.id);};
   el.appendChild(x);}
  el.onclick=function(){if(window.teamNative)teamNative.tabSelect(t.id);};
  bar.appendChild(el);
  if(t.active&&activeId!==lastActive)el.scrollIntoView({block:'nearest',inline:'nearest'});});
 if(activeId===lastActive)bar.scrollLeft=keepLeft;
 lastActive=activeId;navState();}
window.__tabsEvent=render;
if(window.teamNative&&teamNative.tabsState){render(teamNative.tabsState());setInterval(function(){try{render(teamNative.tabsState())}catch(e){}},800);}
</script></body></html>`;
const tabBarUrl=()=>'data:text/html;charset=utf-8,'+encodeURIComponent(TAB_BAR_HTML);
// Tab bar dimuat dari berkas lokal (bukan data URL) agar preload pasti
// berjalan seperti pada UI Beranda; data URL hanya cadangan bila tulis
// berkas gagal.
function loadTabBar(){if(!tabBarView||isGone(tabBarView))return Promise.resolve();
 try{const f=path.join(app.getPath('userData'),'tabbar.html');
  fs.writeFileSync(f,TAB_BAR_HTML);
  return tabBarView.webContents.loadFile(f).then(()=>renderTabs());}
 catch(e){return tabBarView.webContents.loadURL(tabBarUrl())
  .then(()=>renderTabs()).catch(()=>{});}}
// UI internal (Beranda + tab bar) hanya boleh memuat berkas lokalnya.
// Bila URL-nya sudah tertimpa halaman akun/error, pulihkan dari berkas
// lokal; jangan pernah menampilkan halaman error akun di view internal.
function isLocalHomeUrl(u){return /^file:/i.test(u||'')&&/web[\\/]index\.html/i.test(decodeURIComponent(u||''));}
function isLocalTabBarUrl(u){return (/^file:/i.test(u||'')&&/tabbar\.html/i.test(u||''))||String(u||'').startsWith('data:text/html');}
function recoverInternal(kind){
 if(kind==='tab-bar'){loadTabBar().catch(()=>{});return;}
 if(homeView&&!isGone(homeView))
  homeView.webContents.loadFile(path.join(__dirname,'web','index.html')).catch(()=>{});}
function ensureInternalUi(){
 try{if(homeView&&!isGone(homeView)){const u=homeView.webContents.getURL();
  if(u&&!isLocalHomeUrl(u))recoverInternal('main-ui');}}catch(_){}
 try{if(tabBarView&&!isGone(tabBarView)){const u=tabBarView.webContents.getURL();
  if(u&&!isLocalTabBarUrl(u))recoverInternal('tab-bar');}}catch(_){}}
let ST={probes:{},downloads:[],decisions:[],queue:[],vpn:{state:'mati',detail:'Tunnel sistem tidak dibundel di Electron; pakai VPN sistem/proxy per akun.'},ip:{before:'',after:''},proxies:{},blockedProxies:{},route:{desired:'direct',gen:0,state:'direct',reason:'',verifiedAt:0},schedules:{},vpnGlobal:{on:false,proxy:''},tokenProbe:{},accountTabs:[],closedTabs:[]};
const DEAD_PROXY='socks5://127.0.0.1:9'; /* fail-closed dead-end Tahap 0 */
const stateFile=()=>path.join(app.getPath('userData'),'native-state.json');
const validProxy=p=>/^(https?|socks[45]):\/\/[^\s/:@]+(:[^\s/@]+)?@?[^\s/:]+:\d{1,5}$/i.test(p||'')||/^[^\s/:]+:\d{1,5}$/.test(p||'');
function loadState(){try{Object.assign(ST,JSON.parse(fs.readFileSync(stateFile(),'utf8')))}catch(e){}
 ST.blockedProxies=ST.blockedProxies||{};
 ST.route=ST.route||{desired:(ST.vpnGlobal&&ST.vpnGlobal.on)?'vpn':'direct',gen:0,
  state:(ST.vpnGlobal&&ST.vpnGlobal.on)?'pending':'direct',reason:'',verifiedAt:0};
 /* Tahap 0: ON lama tidak diwarisi sebagai terbukti. Proxy valid ->
    pending sampai probe IP membuktikan berubah; proxy tidak valid ->
    blocked dead-end, bukan jatuh ke direct. */
 if(ST.route.desired=='vpn'){
  ST.vpnGlobal={on:true,proxy:(ST.vpnGlobal&&ST.vpnGlobal.proxy)||''};
  if(!validProxy(ST.vpnGlobal.proxy)){ST.route.state='blocked';
   ST.route.reason='Proxy global tidak valid/kosong — fail-closed dead-end.'}
  else if(ST.route.state=='verified'&&Date.now()-(ST.route.verifiedAt||0)>15*60*1000)
   ST.route.state='pending';
 }else{ST.route.state='direct';ST.vpnGlobal={on:false,proxy:(ST.vpnGlobal&&ST.vpnGlobal.proxy)||''}}}
function saveState(){try{fs.writeFileSync(stateFile(),JSON.stringify(ST))}catch(e){}
 if(homeView&&!isGone(homeView))homeView.webContents.send('team:event',JSON.stringify(ST));}
function chromeUA(){const c=process.versions.chrome||'131.0.0.0';const os=process.platform==='darwin'?'Macintosh; Intel Mac OS X 10_15_7':'Windows NT 10.0; Win64; x64';
 return 'Mozilla/5.0 ('+os+') AppleWebKit/537.36 (KHTML, like Gecko) Chrome/'+c+' Safari/537.36';}
const OK_ORIGIN=/^https:\/\/([^/]+\.)?(muse\.ai|meta\.com|facebook\.com|google\.com|googleusercontent\.com)(\/|$)/;
// v0.6.7: domain navigasi tepercaya lebih luas dari OK_ORIGIN (izin
// perangkat tetap sempit). Alur login Muse bisa melewati meta.ai,
// instagram.com (Accounts Center), googleapis.com, dan gstatic.com;
// sebelumnya hop itu dilempar ke browser luar sehingga akun baru
// (ke-13+) tampak tidak bisa dimasukkan/diaktifkan di Muse Team.
const NAV_DOMAINS=['muse.ai','meta.com','meta.ai','facebook.com','fb.com','instagram.com','google.com','googleusercontent.com','googleapis.com','gstatic.com'];
function navHost(url){try{return new URL(url).hostname.toLowerCase();}catch(e){return '';}}
function isTrustedNav(url){let u;try{u=new URL(url);}catch(e){return false;}
 if(u.protocol!=='https:'&&u.protocol!=='http:')return false;
 const h=u.hostname.toLowerCase();
 return NAV_DOMAINS.some(d=>h===d||h.endsWith('.'+d));}
function httpsUrl(url){try{const u=new URL(url);u.protocol='https:';return u.href;}catch(e){return url;}}
function isMuseHost(url){const h=navHost(url);return h==='muse.ai'||h.endsWith('.muse.ai');}
function configureSession(ses,accountId){
 ses.setUserAgent(chromeUA());
 const clipPerms=['notifications','media','geolocation','clipboard-sanitized-write','clipboard-read'];
 ses.setPermissionRequestHandler((wc,permission,cb)=>{const url=wc.getURL();
  cb(OK_ORIGIN.test(url)&&clipPerms.includes(permission));});
 /* v0.7.1 copy-paste dua arah: Clipboard API muse.ai butuh izin
    baca+tulis; hanya origin tepercaya, situs lain tetap ditolak. */
 if(ses.setPermissionCheckHandler)ses.setPermissionCheckHandler((wc,permission,origin)=>
  OK_ORIGIN.test(origin||'')&&clipPerms.includes(permission));
 if(ses.__hooked)return; ses.__hooked=true;
 ses.on('will-download',(ev,item)=>{
  // v0.6.0: nama aman + ekstensi dari MIME; sesudah selesai berkas
  // divalidasi (ukuran + magic bytes media) agar halaman error tidak
  // tersimpan sebagai .mp4 palsu yang gagal dibuka/dibagikan.
  const mime=(item.getMimeType()||'').split(';')[0].trim().toLowerCase();
  const extByMime={'video/mp4':'mp4','video/webm':'webm','video/quicktime':'mov','audio/mpeg':'mp3','audio/mp4':'m4a','image/png':'png','image/jpeg':'jpg','application/pdf':'pdf','application/json':'json','application/zip':'zip'};
  let fname=path.basename(item.getFilename()||'unduhan').replace(/[<>:"/\\|?*\u0000-\u001f]/g,'_');
  if(extByMime[mime]&&!/\.[a-z0-9]{2,5}$/i.test(fname))fname+='.'+extByMime[mime];
  try{item.pause();}catch(_){} /* dialog tidak menahan aliran blob/http */
  const target=dialog.showSaveDialogSync({defaultPath:path.join(app.getPath('downloads'),fname)});
  if(!target){item.cancel();return;} item.setSavePath(target);try{item.resume();}catch(_){}
  item.on('updated',(e,state)=>{if(state==='interrupted'&&item.canResume()){try{item.resume();}catch(_){}}});
  item.once('done',(e,state)=>{
   let finalPath=target,detail='';
   try{
    const size=fs.statSync(target).size;
    if(state!=='completed'||size===0)throw new Error('unduhan tidak selesai/kosong');
    const fd=fs.openSync(target,'r');const head=Buffer.alloc(512);
    const n=fs.readSync(fd,head,0,512,0);fs.closeSync(fd);
    const h=head.subarray(0,n);
    const sniff=(h.length>=12&&h.toString('ascii',4,8)==='ftyp')?(h.toString('ascii',8,12).startsWith('qt')?'video/quicktime':'video/mp4')
      :(h[0]===0x1a&&h[1]===0x45&&h[2]===0xdf&&h[3]===0xa3)?'video/webm'
      :h.toString('ascii',0,4)==='%PDF'?'application/pdf'
      :(h[0]===0x89&&h.toString('ascii',1,4)==='PNG')?'image/png'
      :(h[0]===0xff&&h[1]===0xd8)?'image/jpeg':null;
    const wantsMedia=/^(video|audio)\//.test(mime)||/\.(mp4|webm|mov|mkv|mp3|m4a|wav)$/i.test(target);
    if(wantsMedia&&!sniff)throw new Error('isi berkas bukan media valid (kemungkinan halaman error/sesi kedaluwarsa) — muat ulang chat lalu unduh lagi');
    if(sniff&&extByMime[sniff]&&path.extname(target).toLowerCase()!=='.'+extByMime[sniff]){
     finalPath=target.replace(/\.[^.]*$/,'')+'.'+extByMime[sniff];
     if(fs.existsSync(finalPath))finalPath=finalPath.replace(/(\.[^.]*)$/,' ('+Date.now()+')$1');
     fs.renameSync(target,finalPath);}
    ST.downloads.unshift({name:path.basename(finalPath),accountId:accountId||'',ts:Date.now(),size,state:'completed'});saveState();
   }catch(err){
    detail=String(err&&err.message||err);
    try{fs.unlinkSync(target);}catch(_){}
    ST.downloads.unshift({name:path.basename(target),accountId:accountId||'',ts:Date.now(),size:0,state:'gagal: '+detail});saveState();
    dialog.showErrorBox('Unduhan gagal / Download failed',detail);
   }});});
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
    var btns=Array.prototype.slice.call(document.querySelectorAll('button,a')).filter(function(b){return !b.disabled&&b.getAttribute('aria-disabled')!=='true'});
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
// target = WebContentsView tab akun (atau BrowserWindow popup).
async function probe(id,target,deep){try{if(isGone(target))return;
 const raw=await wcOf(target).executeJavaScript(probeJs(!!deep));
 const r=typeof raw==="string"?JSON.parse(raw):raw; if(!r||r.error)return;
 const old=ST.probes[id]||{};
 const keep=(nv,ov)=>nv!=null&&nv!==""?nv:(ov!=null?ov:null);
 ST.probes[id]={loggedIn:r.loggedIn,quotaPct:keep(r.quotaPct,old.quotaPct),quotaText:keep(r.quotaText,old.quotaText)||"belum terbaca",weeklyPct:keep(r.weeklyPct,old.weeklyPct),weeklyText:keep(r.weeklyText,old.weeklyText)||"",redeemPct:keep(r.redeemPct,old.redeemPct),redeemText:keep(r.redeemText,old.redeemText)||"",weeklyResetText:keep(r.weeklyResetText,old.weeklyResetText)||"",weeklyResetAt:keep(r.weeklyResetAt,old.weeklyResetAt),avatar:keep(r.avatar,old.avatar)||"",plan:keep(r.plan,old.plan)||"",ts:Date.now()};
 (r.decisions||[]).forEach(d=>{const txt=typeof d==="string"?d:d.text;if(!txt)return;const did=id+"-"+txt;if(!ST.decisions.find(x=>x.id===did))
  ST.decisions.unshift({id:did,accountId:id,text:txt,ts:Date.now(),status:"menunggu"});});
 saveState();}catch(e){}}
const errDetail=e=>'Kode error / Error code: '+((e&&e.code)||'tidak diketahui / unknown')+' '+String((e&&e.message)||e||'');
// Halaman error HANYA untuk tab akun/popup OAuth. View internal
// (Beranda/tab bar) tidak pernah ditimpa: ia dipulihkan dari berkas lokal.
function errorPage(target,url,detail,accountId){
 if(accountId==='main-ui'||accountId==='tab-bar'){recoverInternal(accountId);return;}
 if(isGone(target))return;
 const safe=String(detail||'Kode error / Error code: tidak diketahui / unknown').replace(/[<>&]/g,'');
 const who=String(accountId||'').replace(/[<>&]/g,'');
 const retry=(url&&OK_ORIGIN.test(url))?url:'https://muse.ai';
 wcOf(target).loadURL('data:text/html;charset=utf-8,'+encodeURIComponent('<meta charset=utf-8><body style="font-family:sans-serif;padding:2em"><h2>Gagal memuat / Failed</h2>'+(who?'<p>Tab akun / Account tab: '+who+'</p>':'')+'<p>'+safe+'</p><p>Sesi login tidak dihapus. UI Beranda Muse Team tetap utuh di tab Beranda. Tab lain tidur otomatis demi memori; klik Coba lagi atau klik tab ini lagi. / Login session is kept. The Muse Team home UI stays intact on the Beranda tab. Other tabs sleep automatically to save memory; click Retry or click this tab again.</p><p><a href="'+retry+'">Coba lagi / Retry</a></p></body>')).catch(()=>{});}
// Pemulihan renderer v0.6.0: layar putih saat chat biasanya renderer
// Chromium mati/tidak responsif (tekanan memori/GPU), bukan sesi hilang.
// Muat ulang URL terakhir maks 3x/2 menit pada session partition yang
// sama; cache/cookie tidak dihapus. Log lokal tanpa query URL/token.
function rendererLog(kind,accountId,detail,url){
 let safe='';try{const u=new URL(url||'');safe=u.origin+u.pathname;}catch(e){}
 const entry={ts:Date.now(),kind,accountId:accountId||'',detail:String(detail||'').slice(0,300),url:safe};
 ST.crash=entry;saveState();
 try{const f=path.join(app.getPath('userData'),'renderer-log.txt');
  let old='';try{old=fs.readFileSync(f,'utf8')}catch(e){}
  fs.writeFileSync(f,(old+JSON.stringify(entry)+'\n').slice(-60000));}catch(e){}
}
// target = WebContentsView (Beranda/tab bar/tab akun) atau BrowserWindow
// (popup OAuth); pemulihan bekerja pada webContents-nya.
function attachRendererRecovery(target,accountId,fallbackUrl){
 const wc=wcOf(target);let times=[],pending=false,unresponsive=false,lastUrl=fallbackUrl||'https://muse.ai';
 const isInternal=accountId==='main-ui'||accountId==='tab-bar';
 let lastFail=null; // {code,desc,url} kegagalan muat terakhir tab ini
 const remember=u=>{if(u&&OK_ORIGIN.test(u))lastUrl=u;};
 wc.on('did-start-navigation',(_e,u,_i,main)=>{if(main)remember(u);});
 wc.on('did-navigate',(_e,u)=>remember(u));
 wc.on('did-navigate-in-page',(_e,u,main)=>{if(main)remember(u);});
 function schedule(reason,url){
  if(isGone(target))return false;
  if(pending)return true; // pemulihan sudah berjalan: jangan timpa error
  const now=Date.now();times=times.filter(t=>now-t<=120000);
  if(times.length>=5){rendererLog('renderer-recovery-exhausted',accountId,reason,url||lastUrl);
   if(isInternal){ // UI internal: pulihkan berkas lokal, bukan error page
    times=[];pending=true;
    setTimeout(()=>{pending=false;recoverInternal(accountId);},5000);
    return true;}
   // Tab akun: halaman error berkode hanya di tab akun ini.
   errorPage(target,(lastFail&&lastFail.url)||url||lastUrl,
    lastFail?('Kode error / Error code: '+lastFail.code+' '+lastFail.desc)
     :'Kode error / Error code: tidak diketahui / unknown ('+reason+')',accountId);
   return true;}
  times.push(now);pending=true;
  const attempt=times.length,delay=[800,2000,5000,10000,20000][attempt-1]||20000;
  rendererLog('renderer-recovery',accountId,reason+' attempt='+attempt+' delayMs='+delay,url||lastUrl);
  setTimeout(()=>{pending=false;if(isGone(target))return;
   const dest=(url&&OK_ORIGIN.test(url))?url:lastUrl;
   // reload() mempertahankan riwayat/session; loadURL hanya bila
   // renderer benar-benar gone dan reload tidak lagi bermakna.
   if(isInternal)recoverInternal(accountId);
   else if(reason.startsWith('render-process-gone'))
    wc.loadURL(dest).catch(e=>{lastFail={code:(e&&e.code)||'unknown',desc:String((e&&e.message)||e),url:dest};
     schedule('loadURL-rejected code='+lastFail.code,dest);});
   else wc.reload();},delay);
  return true;
 }
 wc.on('render-process-gone',(_e,details)=>{
  const reason='render-process-gone reason='+(details&&details.reason||'unknown')+
   ' exitCode='+(details&&details.exitCode);
  rendererLog('render-process-gone',accountId,reason,lastUrl);
  schedule(reason,lastUrl);
 });
 wc.on('unresponsive',()=>{
  unresponsive=true;
  rendererLog('renderer-unresponsive',accountId,'webContents unresponsive',lastUrl);
  // Beri Chromium kesempatan pulih sendiri; reload hanya bila tetap
  // tidak responsif sesudah 15 detik dan belum ada pemulihan berjalan.
  setTimeout(()=>{if(!isGone(target)&&unresponsive)
   schedule('renderer-unresponsive-timeout',lastUrl);},15000);
 });
 wc.on('responsive',()=>{unresponsive=false;
  rendererLog('renderer-responsive',accountId,'recovered without reload',lastUrl);});
 wc.on('did-fail-load',(_e,code,desc,url,main)=>{
  if(!main||code===-3)return;
  if(/^(data:|about:)/i.test(url||''))return; // halaman error itu sendiri
  lastFail={code,desc,url};
  rendererLog('did-fail-load',accountId,'code='+code+' '+desc,url);
  if(isInternal){schedule('did-fail-load code='+code,url);return;}
  // v0.6.0: akun baru (ke-13+) gagal memuat langsung tampil error tanpa
  // kode. Semua kode kini dicoba ulang terbatas; percobaan >=2 bersihkan
  // cache (bukan cookie/login); rute tidak dipaksa langsung (proxy basi
  // per akun/global bisa memblokir partition baru).
  const tries=times.length;
  if(tries>=1&&accountId!=='main-ui'&&accountId!=='tab-bar'){try{wc.session.clearCache();}catch(e){}}
  /* Tahap 0 fail-closed: kegagalan muat TIDAK memaksa rute langsung;
     rute terpilih (proxy/blocked) tetap berlaku sampai Nova mengubahnya. */
  if(schedule('did-fail-load code='+code,url))return;
  errorPage(target,url||lastUrl,'Kode error / Error code: '+code+' '+desc,accountId);
 });
 // Watchdog layar putih: SPA selesai dimuat tetapi body benar-benar
 // kosong sesudah jeda render. Hanya URL tepercaya, retry terbatas.
 wc.on('did-finish-load',()=>{
  const checkUrl=wc.getURL();if(!OK_ORIGIN.test(checkUrl))return;
  setTimeout(async()=>{if(isGone(target)||wc.getURL()!==checkUrl)return;
   try{const blank=await wc.executeJavaScript(
    "(()=>{const b=document.body;return !b||((b.innerText||'').trim().length===0&&b.children.length===0);})()");
    if(blank)schedule('blank-page-watchdog',checkUrl);}catch(e){}
  },8000);
 });
 return {reset:()=>{times=[];},
  // Penolakan loadURL masuk jalur retry yang sama (bukan error page
  // seketika yang menimpa tab/UI selagi retry terjadwal).
  fail:(e,url)=>{if(isInternal){schedule('loadURL-rejected',url);return;}
   lastFail={code:(e&&e.code)||'unknown',desc:String((e&&e.message)||e),url:url||lastUrl};
   if(!schedule('loadURL-rejected code='+lastFail.code,url||lastUrl))
    errorPage(target,url||lastUrl,errDetail(e),accountId);}};
}
function routeGenBump(desired,state,reason=''){ST.route.gen=(ST.route.gen||0)+1;
 ST.route.desired=desired;ST.route.state=state;ST.route.reason=reason;
 if(state!='verified')ST.route.verifiedAt=0;
 ST.vpnGlobal.on=(desired=='vpn');return ST.route.gen}
function applyRoute(ses,id){const g=ST.vpnGlobal||{};
 /* Fail-closed: rute terpilih yang tidak terbukti/tidak valid diarahkan
    ke dead-end, tidak pernah diam-diam ke direct. Direct hanya bila
    Nova memilihnya (desired direct) dan akun itu tanpa proxy. */
 if(ST.route.desired=='vpn'){
  if(ST.route.state=='blocked'||!validProxy(g.proxy))
   ses.setProxy({proxyRules:DEAD_PROXY}).catch(()=>{});
  else ses.setProxy({proxyRules:g.proxy}).catch(()=>{});}
 else if(id&&ST.blockedProxies&&ST.blockedProxies[id])
  ses.setProxy({proxyRules:DEAD_PROXY}).catch(()=>{});
 else if(id&&ST.proxies[id]){
  if(validProxy(ST.proxies[id]))ses.setProxy({proxyRules:ST.proxies[id]}).catch(()=>{});
  else ses.setProxy({proxyRules:DEAD_PROXY}).catch(()=>{});}
 else ses.setProxy({mode:'direct'}).catch(()=>{});}
function applyGlobalProxy(){applyRoute(session.defaultSession);
 const ids=new Set([...Object.keys(ST.proxies||{}),
  ...Object.keys(ST.blockedProxies||{}),...accountTabs.keys()]);
 ids.forEach(id=>applyRoute(session.fromPartition('persist:'+id),id));
 if(ST.route.desired!='vpn')
  ST.vpn={state:'mati',detail:'Rute langsung pilihan Nova (proxy per akun tetap berlaku bila diisi).',gen:ST.route.gen};
 else if(ST.route.state=='blocked'||!validProxy(ST.vpnGlobal.proxy))
  ST.vpn={state:'blocked',detail:ST.route.reason||'Rute terpilih tidak terbukti — fail-closed dead-end, tidak jatuh ke langsung.',gen:ST.route.gen};
 else if(ST.route.state=='verified')
  ST.vpn={state:'menyala',detail:'Proxy global terverifikasi IP berubah.',gen:ST.route.gen};
 else ST.vpn={state:'menyiapkan',detail:'Proxy global diterapkan, menunggu bukti IP berubah (belum ON).',gen:ST.route.gen};
 saveState();}
// Buka/aktifkan tab akun di jendela utama (tab lazy v0.6.5, tanpa batas
// jumlah: akun ke-13/20/50 sama saja). probeOnly membangunkan view
// tanpa mengaktifkan agar probe tidak mengganggu tab yang dilihat.
function openAccount(accountId,url,opts={}){
 let id=String(accountId||'utama').replace(/[^A-Za-z0-9_-]/g,'-'); if(!id.startsWith('akun-'))id='akun-'+id;
 if(!mainWin||mainWin.isDestroyed())createMain();
 let e=accountTabs.get(id);
 if(!e){e={view:null,title:prettyTabTitle(id),lastUsed:Date.now(),
   url:url||'https://muse.ai',recovery:null};
  accountTabs.set(id,e);} // tab terdaftar lazy; jumlah tab tak dibatasi
 e.lastUsed=Date.now();ST.closedTabs=(ST.closedTabs||[]).filter(x=>x!==id);persistTabs();
 if(opts.probeOnly){const view=ensureView(id,url);renderTabs();
  probe(id,view);return view;}
 activateTab(id); // ensureView di dalam: tab tidur dibangunkan
 if(url&&!/^https:\/\/muse\.ai\/?$/.test(url))ensureView(id,url);
 probe(id,e.view);return e.view;}
// Popup login OAuth tetap BrowserWindow terpisah (alur OAuth butuh
// window sendiri), session partition sama dengan tab akunnya. Sesudah
// popup ditutup fokus kembali ke tab akun; bila tab masih di halaman
// login, muat ulang agar sesi baru terbaca.
function openPopup(id,url){const ses=session.fromPartition('persist:'+id);configureSession(ses,id);
 const p=new BrowserWindow({width:900,height:760,title:'Masuk / Sign in — '+id,
  webPreferences:{session:ses,preload:path.join(__dirname,'account-preload.js'),contextIsolation:true,nodeIntegration:false,sandbox:true,backgroundThrottling:true}});
 const recovery=attachRendererRecovery(p,id,url);attachContextMenu(p);attachOpen(p,id);
 p.on('closed',()=>{if(!accountTabs.has(id)||!mainWin||mainWin.isDestroyed())return;
  activateTab(id);mainWin.show();mainWin.focus();
  const e=accountTabs.get(id);
  if(e&&e.view&&!isGone(e.view)){const wc=e.view.webContents;
   if(/login|sign-?in|auth/i.test(wc.getURL()))wc.reload();}});
 p.loadURL(url).catch(e=>recovery.fail(e,url));return p;}
function guardNav(target){const check=(e,url)=>{if(/^(about:|blob:|data:)/i.test(url))return;
  if(isTrustedNav(url)){ // tetap internal; http tepercaya dinaikkan https
   if(/^http:/i.test(url)){e.preventDefault();
    wcOf(target).loadURL(httpsUrl(url)).catch(()=>{});}
   return;}
  e.preventDefault();if(/^https?:\/\//i.test(url))shell.openExternal(url);};
 wcOf(target).on('will-navigate',check);wcOf(target).on('will-redirect',check);}
function attachOpen(target,accountId){if(accountId)guardNav(target);
 else{ // Beranda: UI utama tidak boleh dinavigasi ke halaman akun/situs
  // lain; tautan tepercaya membuka tab akun internal, tautan tak
  // tepercaya ke browser luar.
  const homeCheck=(e,url)=>{if(/^(file:|data:|about:|blob:)/i.test(url))return;
   e.preventDefault();
   const frag=url.split('#')[1]||'';
   if(isTrustedNav(url))
    openAccount(frag.startsWith('akun-')?frag:'akun-utama',
     isMuseHost(url)?httpsUrl(url.split('#')[0]):'https://muse.ai');
   else if(/^https?:\/\//i.test(url))shell.openExternal(url);};
  wcOf(target).on('will-navigate',homeCheck);
  wcOf(target).on('will-redirect',homeCheck);}
 wcOf(target).setWindowOpenHandler(({url,frameName})=>{
 if(accountId&&(frameName==='mt-beranda'||/^https:\/\/([^/]+\.)?muse\.ai\/#mt-beranda/.test(url))){
  if(mainWin&&!mainWin.isDestroyed()){activateTab('home');mainWin.show();mainWin.focus();}}
 else if(isTrustedNav(url)&&!accountId){const frag=url.split('#')[1]||'';
  // Buka panel akun dari Beranda: SELALU tab akun internal Muse Team
  // (akun ke-13/20/50 sama saja), tidak pernah browser luar.
  openAccount(frameName&&frameName!=='_blank'?frameName:(frag.startsWith('akun-')?frag:'akun-utama'),
   isMuseHost(url)?httpsUrl(url.split('#')[0]):'https://muse.ai');}
 else if(accountId&&isMuseHost(url)){
  // window.open muse.ai dari tab akun dimuat di tab akun yang sama
  // (sesi partition sama), bukan window/browser baru.
  const dest=httpsUrl(url);
  if(accountTabs.has(accountId)){activateTab(accountId);
   const e=accountTabs.get(accountId);
   if(e&&e.view&&!isGone(e.view)&&e.view.webContents.getURL()!==dest){
    e.url=dest;
    e.view.webContents.loadURL(dest).catch(err=>{
     if(e.recovery)e.recovery.fail(err,dest);});}}
  else wcOf(target).loadURL(dest).catch(()=>{});}
 else if(accountId&&isTrustedNav(url))openPopup(accountId,httpsUrl(url));
 else if(/^https?:\/\//i.test(url))shell.openExternal(url);
 return{action:'deny'};});}
const SEND_JS=text=>`(()=>{const el=document.querySelector('[contenteditable="true"],textarea');if(!el)return 'no-composer';
 el.focus();document.execCommand('insertText',false,${JSON.stringify(text)});
 if(el.tagName==='TEXTAREA'){el.value=${JSON.stringify(text)};el.dispatchEvent(new Event('input',{bubbles:true}));}
 const btn=[...document.querySelectorAll('button')].find(b=>/kirim|send/i.test(b.getAttribute('aria-label')||b.innerText));
 if(btn){btn.click();return 'clicked';}el.dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',bubbles:true}));return 'enter';})()`;
async function processQueue(item){item.status='mengirim';saveState();
 const view=openAccount(item.accountId); await new Promise(r=>setTimeout(r,2500));
 try{if(isGone(view))throw new Error('tab akun ditutup sebelum terkirim');
  const r=await view.webContents.executeJavaScript(SEND_JS(item.text));
  await new Promise(r=>setTimeout(r,3000));
  const seen=await view.webContents.executeJavaScript('document.body.innerText.includes('+JSON.stringify(item.text.slice(0,60))+')');
  item.status=seen?'terkirim-terverifikasi':'gagal: tidak terverifikasi ('+r+')';
 }catch(e){item.status='gagal: '+e.message;} item.ts=Date.now();saveState();probe(item.accountId,view);}
function notify(title,body){if(Notification.isSupported())new Notification({title,body}).show();}
async function checkIp(){const gen=ST.route.gen;
 try{const r=await session.defaultSession.fetch('https://api.ipify.org?format=json');
  const ip=(await r.json()).ip;if(!ip)return;
  if(gen!==ST.route.gen)return; /* hasil generasi basi dibuang */
  if(ST.route.desired=='vpn'){ST.ip.after=ip;
   if(ST.ip.before&&ip!==ST.ip.before){ST.route.state='verified';
    ST.route.verifiedAt=Date.now();ST.route.reason='';applyGlobalProxy();return}
   if(ST.ip.before&&ip===ST.ip.before){ST.route.state='blocked';
    ST.route.reason='IP sama sebelum/sesudah — rute tidak terbukti, fail-closed.';
    applyGlobalProxy();return}}
  else ST.ip.before=ip;
  ST.ip.ts=Date.now();saveState();}catch(e){
  if(gen===ST.route.gen&&ST.route.desired=='vpn'&&ST.route.state!='blocked'){
   /* probe gagal lewat rute terpilih: belum terbukti, bukan ON */
   ST.route.state='pending';saveState()}}}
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
   // Satu tab pada satu waktu; tab baru dibuat tanpa diaktifkan agar
   // tidak mengganggu, sesi partition tetap sama dengan tab manual.
   const view=openAccount(id,null,{probeOnly:true});
   await new Promise(r=>setTimeout(r,3500));
   if(view&&!isGone(view))await probe(id,view,true);
   // v0.6.5: sesudah diprobe tab ditidurkan (kecuali sedang dilihat)
   // agar probe 20+ akun tidak menumpuk renderer hidup.
   if(activeTabId!==id)hibernateTab(id);
   await new Promise(r=>setTimeout(r,700));
  }
 }finally{
  ST.tokenProbe={running:false,current:'',done:canon.length,total:canon.length,
   startedAt,finishedAt:Date.now()};
  saveState();
 }
 return 'ok';}

// Bangunkan semua akun BERURUTAN satu-satu (probeOnly) lalu tidurkan
// tabnya: 20+ akun terdaftar/diprobe tanpa 20 renderer hidup sekaligus
// (penyebab akun ke-13 gagal memuat). Tab tetap ada di strip (💤),
// klik tab membangunkan penuh dari sesi yang sama.
async function wakeAll(ids){
 const canon=[...new Set((ids||[]).map(x=>{let id=String(x||'').replace(/[^A-Za-z0-9_-]/g,'-');
  return id.startsWith('akun-')?id:'akun-'+id;}))].filter(Boolean);
 if(!canon.length)return 'kosong';
 notify('Bangunkan akun',canon.length+' akun berurutan; tab tidur tetap di strip, klik untuk membuka.');
 for(const id of canon){
  const view=openAccount(id,null,{probeOnly:true});
  await new Promise(r=>setTimeout(r,3000));
  if(view&&!isGone(view))await probe(id,view);
  if(activeTabId!==id)hibernateTab(id);
  await new Promise(r=>setTimeout(r,400));}
 notify('Bangunkan akun selesai',canon.length+' akun sudah dibangunkan/diprobe berurutan.');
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


// v0.6.8: cek update berchecksum + diagnostik lokal + notifikasi room.
// Unduh update hanya dari rilis resmi repo kita, hash SHA-256 wajib
// cocok sebelum berkas dinyatakan tersimpan; tidak pasang otomatis.
function redactText(raw){let s=String(raw??'');
 s=s.replace(/-----BEGIN [^-]+-----[\s\S]*?-----END [^-]+-----/g,'[REDACTED-KEY]');
 s=s.replace(/\b(PrivateKey|PresharedKey|PublicKey)\s*=\s*\S+/gi,'$1=[redacted]');
 s=s.replace(/\beyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\b/g,'[jwt]');
 s=s.replace(/\b(?:AKIA[0-9A-Z]{16}|AIza[0-9A-Za-z_-]{20,}|gh[opsur]_[A-Za-z0-9]{20,}|sk-[A-Za-z0-9_-]{12,}|xox[baprs]-[A-Za-z0-9-]{10,})\b/g,'[token]');
 s=s.replace(/\b(cookie|set-cookie)\s*:\s*[^\r\n]+/gi,'$1: [redacted]');
 s=s.replace(/([a-z][a-z0-9+.-]*:\/\/)[^\s/@:]+(?::[^\s/@]*)?@/gi,'$1[redacted]@');
 s=s.replace(/[A-Z0-9._%+-]+@[A-Z0-9.-]+\.[A-Z]{2,}/gi,'[email]');
 s=s.replace(/https?:\/\/[^\s"']+/gi,u=>{try{const x=new URL(u);
  return x.origin+x.pathname+(x.search?'?[query]':'')}catch(e){return'[url]'}});
 s=s.replace(/\b(Bearer|Basic)\s+[A-Za-z0-9._~+\/-]+=*/gi,'$1 [token]');
 s=s.replace(/\b(password|passwd|pwd|token|secret|api[_-]?key|cookie|authorization|private[_-]?key|session)\b\s*[:=]\s*[^\s,;]+/gi,'$1=[redacted]');
 s=s.replace(/\b(?:\d{1,3}\.){3}\d{1,3}\b/g,'[ip]');
 s=s.replace(/\b(?:[A-Fa-f0-9]{1,4}:){2,7}[A-Fa-f0-9]{1,4}\b/g,'[ip6]');
 s=s.replace(/\b(?:\+?62|0)8\d{7,12}\b/g,'[phone]');
 s=s.replace(/\b[A-Fa-f0-9]{32,}\b/g,'[hex]');
 s=s.replace(/\b[A-Za-z0-9+\/]{48,}={0,2}\b/g,'[base64]');
 s=s.replace(/\bakun-[A-Za-z0-9_-]+\b/g,'akun-[id]');
 return s}
function diagnosticsText(){
 let log='';try{log=fs.readFileSync(path.join(app.getPath('userData'),
  'renderer-log.txt'),'utf8').slice(-12000)}catch(e){}
 return redactText(JSON.stringify({crash:ST.crash||null,
  route:{desired:ST.route.desired,state:ST.route.state,gen:ST.route.gen}})+'\n'+log);}
function downloadUpdate(url,name,sha256){
 return new Promise(resolve=>{
  const expected=String(sha256||'').toLowerCase();
  let first;try{first=new URL(String(url||''))}catch(e){
   return resolve({ok:false,detail:'URL tidak valid'})}
  if(first.protocol!=='https:'||first.hostname!=='github.com'||
     !first.pathname.startsWith('/looperid/muse-team-hub/releases/download/'))
   return resolve({ok:false,detail:'URL bukan aset rilis resmi looperid/muse-team-hub'});
  if(!/^[a-f0-9]{64}$/.test(expected))
   return resolve({ok:false,detail:'checksum SHA-256 tidak valid'});
  const safe=path.basename(String(name||'muse-team-update')).replace(/[^\w.\- ]/g,'_');
  const dest=path.join(app.getPath('downloads'),safe);
  const part=dest+'.part';
  const allowed=new Set(['github.com','objects.githubusercontent.com',
   'release-assets.githubusercontent.com']);
  const get=(u,left)=>{
   let parsed;try{parsed=new URL(u)}catch(e){
    return resolve({ok:false,detail:'URL pengalihan tidak valid'})}
   if(parsed.protocol!=='https:'||!allowed.has(parsed.hostname))
    return resolve({ok:false,detail:'pengalihan ke host tak diizinkan: '+parsed.hostname});
   https.get(parsed,{headers:{'User-Agent':'MuseTeam/'+app.getVersion()}},res=>{
    if(res.statusCode>=301&&res.statusCode<=308&&res.headers.location){
     res.resume();
     if(left<=0)return resolve({ok:false,detail:'terlalu banyak pengalihan'});
     return get(new URL(res.headers.location,parsed).href,left-1);}
    if(res.statusCode<200||res.statusCode>=300){res.resume();
     return resolve({ok:false,detail:'HTTP '+res.statusCode});}
    const hash=crypto.createHash('sha256');
    const out=fs.createWriteStream(part);
    res.on('data',c=>hash.update(c));
    res.pipe(out);
    out.on('finish',()=>out.close(()=>{
     const got=hash.digest('hex');
     if(got!==expected){try{fs.unlinkSync(part)}catch(e){}
      return resolve({ok:false,detail:'checksum tidak cocok',sha256:got});}
     try{fs.renameSync(part,dest)}catch(e){
      try{fs.copyFileSync(part,dest);fs.unlinkSync(part)}catch(e2){
       return resolve({ok:false,detail:String(e2.message||e2)})}}
     ST.downloads.unshift({name:safe,accountId:'',ts:Date.now(),
      size:fs.statSync(dest).size,state:'update-verified'});saveState();
     resolve({ok:true,path:dest,sha256:got});}));
    out.on('error',e=>{try{fs.unlinkSync(part)}catch(_){}
     resolve({ok:false,detail:String(e.message||e)})});
   }).on('error',e=>resolve({ok:false,detail:String(e.message||e)}));
  };
  get(first.href,6);
 });}

function ipc(){const h=(ch,fn)=>ipcMain.on('team:'+ch,(e,...a)=>{e.returnValue=fn(...a);});
 h('copyText',t=>{try{clipboard.writeText(String(t??''));return true}catch(e){return false}});
 h('pasteText',()=>{try{return clipboard.readText()}catch(e){return ''}});
 h('state',()=>JSON.stringify(ST));
 h('tabsState',()=>JSON.stringify(tabsList()));
 h('syncAccountTabs',j=>{let v=[];try{v=JSON.parse(j)}catch(e){}return registerAccountTabs(v)});
 h('tabSelect',id=>{activateTab(String(id||'home'));return 'ok';});
 h('tabClose',id=>closeTab(String(id||'')));
 ipcMain.handle('team:collectSessions',async(_e,j)=>{let ids=[];try{ids=JSON.parse(j)}catch(e){}return collectSessions(ids);});
 ipcMain.handle('team:restoreSessions',async(_e,j)=>{let v=[];try{v=JSON.parse(j)}catch(e){}return restoreSessions(v);});
 h('probeTokens',j=>{let ids=[];try{ids=JSON.parse(j)}catch(e){} probeTokens(ids);return 'ok';});
 h('wakeAll',j=>{let ids=[];try{ids=JSON.parse(j)}catch(e){}
  wakeAll(ids);return 'ok';});
 h('notify',(title,body)=>{notify(String(title||'Muse Team').slice(0,120),String(body||'').slice(0,300));return 'ok';});
 h('diagnostics',()=>diagnosticsText());

 // v0.7.5 unduhan blob streaming desktop (video >50 MB): potongan
 // 256 KB di-ack satu-satu ke berkas .part, validasi ukuran+magic
 // bytes, baru rename. Origin pengirim wajib muse.ai tepercaya dan
 // Nova memilih lokasi lewat dialog sebelum byte pertama ditulis.
 const blobDls=new Map();let prepWin=null,prepTimer=null;
 const closePrep=()=>{if(prepTimer)clearTimeout(prepTimer);prepTimer=null;
  try{if(prepWin&&!prepWin.isDestroyed())prepWin.close();}catch(_){}prepWin=null;};
 ipcMain.handle('team:blobPrepare',async e=>{
  if(!senderOk(e))return{ok:false};
  try{if(!prepWin||prepWin.isDestroyed()){
   prepWin=new BrowserWindow({width:360,height:120,title:'Muse Team Hub',
    alwaysOnTop:true,resizable:false,minimizable:false,maximizable:false,
    webPreferences:{contextIsolation:true,nodeIntegration:false,sandbox:true}});
   prepWin.setMenuBarVisibility(false);
   prepWin.loadURL('data:text/html;charset=utf-8,'+encodeURIComponent(
    '<body style="font-family:system-ui;padding:18px"><b>Menyiapkan unduhan… / Preparing download…</b><p>Video sedang diambil dari agen. Jendela Save As muncul sesudah berkas siap; unduhan besar memang butuh waktu di tahap ini.</p></body>'));
   prepWin.on('closed',()=>{prepWin=null;});}
  prepWin.show();prepWin.focus();
  if(prepTimer)clearTimeout(prepTimer);
  prepTimer=setTimeout(closePrep,180000);return{ok:true};
  }catch(_){return{ok:false};}});
 const senderOk=e=>{try{return OK_ORIGIN.test(e.senderFrame.url||e.sender.getURL());}catch(_){return false;}};
 ipcMain.handle('team:blobBegin',async(e,id,name,mime,size)=>{
  closePrep();
  if(!senderOk(e))return{ok:false,detail:'origin tidak tepercaya'};
  id=String(id||'').replace(/[^A-Za-z0-9_-]/g,'');size=+size||0;
  if(!id||size<0||size>8*1024*1024*1024)return{ok:false,detail:'ukuran tidak valid'};
  let fname=path.basename(String(name||'unduhan')).replace(/[<>:"/\\|?*\u0000-\u001f]/g,'_')||'unduhan';
  const extByMime={'video/mp4':'mp4','video/webm':'webm','video/quicktime':'mov','audio/mpeg':'mp3','audio/mp4':'m4a','image/png':'png','image/jpeg':'jpg','application/pdf':'pdf','application/zip':'zip'};
  const m=String(mime||'').split(';')[0].trim().toLowerCase();
  if(extByMime[m]&&!/\.[a-z0-9]{2,5}$/i.test(fname))fname+='.'+extByMime[m];
  const r=await dialog.showSaveDialog({defaultPath:path.join(app.getPath('downloads'),fname)});
  if(r.canceled||!r.filePath)return{ok:false,detail:'dibatalkan Nova'};
  const part=r.filePath+'.part';
  try{const out=fs.createWriteStream(part);
   blobDls.set(id,{out,part,target:r.filePath,mime:m,expected:size,received:0,failed:''});
   return{ok:true};}catch(err){return{ok:false,detail:String(err.message||err)};}});
 ipcMain.handle('team:blobChunk',async(e,id,buf)=>{
  if(!senderOk(e))return{ok:false,detail:'origin tidak tepercaya'};
  const d=blobDls.get(String(id||''));if(!d)return{ok:false,detail:'unduhan tidak dikenal'};
  const b=Buffer.isBuffer(buf)?buf:Buffer.from(buf);
  if(b.length>524288)return{ok:false,detail:'potongan terlalu besar'};
  if(d.expected>0&&d.received+b.length>d.expected)return{ok:false,detail:'byte melebihi ukuran blob'};
  d.received+=b.length;
  return new Promise(res=>{const ok=d.out.write(b,err=>res(err?{ok:false,detail:String(err.message||err)}:{ok:true}));
   if(!ok)d.out.once('drain',()=>{});});});
 ipcMain.handle('team:blobFinish',async(e,id,ok,detail)=>{
  if(!senderOk(e))return{ok:false};
  const d=blobDls.get(String(id||''));if(!d)return{ok:false};
  blobDls.delete(String(id||''));
  await new Promise(res=>d.out.end(res));
  const fail=msg=>{try{fs.unlinkSync(d.part);}catch(_){}
   ST.downloads.unshift({name:path.basename(d.target),accountId:'',ts:Date.now(),size:d.received,state:'gagal: '+msg});saveState();
   dialog.showErrorBox('Unduhan gagal / Download failed',msg);return{ok:false,detail:msg};};
  if(!ok)return fail(String(detail||'blob tidak terbaca'));
  if(d.expected>0&&d.received!==d.expected)
   return fail('unduhan terputus ('+d.received+'/'+d.expected+' byte) — coba lagi');
  try{const fd=fs.openSync(d.part,'r');const head=Buffer.alloc(512);
   const n=fs.readSync(fd,head,0,512,0);fs.closeSync(fd);const h=head.subarray(0,n);
   const sniff=(h.length>=12&&h.toString('ascii',4,8)==='ftyp')?'video/mp4'
    :(h[0]===0x1a&&h[1]===0x45&&h[2]===0xdf&&h[3]===0xa3)?'video/webm':null;
   if((/^video\//.test(d.mime)||/\.(mp4|webm|mov|mkv)$/i.test(d.target))&&!sniff)
    return fail('isi berkas bukan video valid — muat ulang chat lalu unduh lagi');
   fs.renameSync(d.part,d.target);
   ST.downloads.unshift({name:path.basename(d.target),accountId:'',ts:Date.now(),size:d.received,state:'completed'});saveState();
   return{ok:true,path:d.target};
  }catch(err){return fail(String(err.message||err));}});
 ipcMain.handle('team:downloadUpdate',(_e,url,name,sha)=>downloadUpdate(url,name,sha));
 h('enqueue',(a,t,k)=>{const item={id:'q'+Date.now(),accountId:a,text:t,kind:k||'broadcast',status:'antre',ts:Date.now()};
  ST.queue.unshift(item);saveState();processQueue(item);return item.id;});
 h('schedule',(id,epochMs,a,t)=>{ST.schedules[id]={epochMs,accountId:a,text:t};saveState();armSchedule(id);return 'ok';});
 h('cancelSchedule',id=>{clearTimeout(timers[id]);delete ST.schedules[id];saveState();return 'ok';});
 h('decide',(id,choice)=>{const d=ST.decisions.find(x=>x.id===id);if(!d)return 'tidak-ada';
  d.status=choice;saveState();const view=openAccount(d.accountId);
  setTimeout(()=>{if(!isGone(view))view.webContents.executeJavaScript(`(()=>{const b=[...document.querySelectorAll('button')].find(x=>x.innerText.trim()===${'JSON.stringify(d.text)'});if(b)b.click();})()`).catch(()=>{});},2000);
  return 'ok';});
 h('startVpn',()=>{if(ST.vpnGlobal&&validProxy(ST.vpnGlobal.proxy)){
   routeGenBump('vpn','pending');applyGlobalProxy();checkIp();return ST.vpn.state;}
  /* Profil .conf/.ovpn tidak dijalankan di desktop: rute terpilih
     dinyatakan blocked fail-closed, bukan ON palsu/direct diam-diam. */
  routeGenBump('vpn','blocked','Profil WireGuard/OpenVPN impor tidak dijalankan di Windows/macOS (tunnel tidak dibundel di Electron) sehingga IP tidak berubah. Aktifkan aplikasi Proton VPN/WireGuard resmi sebagai VPN sistem, isi proxy global yang berjalan, atau matikan VPN untuk rute langsung pilihan Nova. Android mendukung WireGuard.');
  applyGlobalProxy();return ST.vpn.state;});
 h('globalProxy',p=>{p=String(p||'').trim();
  if(!p){routeGenBump('direct','direct');ST.vpnGlobal={on:false,proxy:''};
   applyGlobalProxy();return ST.vpn.state}
  if(!validProxy(p)){ST.vpnGlobal={on:true,proxy:p};
   routeGenBump('vpn','blocked','Format proxy global tidak valid. Contoh: http://host:port atau socks5://host:port. Fail-closed dead-end.');
   applyGlobalProxy();return ST.vpn.state}
  ST.vpnGlobal={on:true,proxy:p};routeGenBump('vpn','pending');
  applyGlobalProxy();checkIp();return ST.vpn.state;});
 h('blockRoute',()=>{if(ST.route.desired=='vpn'){
   ST.route.state='blocked';ST.route.verifiedAt=0;
   if(!ST.route.reason)ST.route.reason='Verifikasi IP gagal — fail-closed dead-end.';
   applyGlobalProxy()}return ST.vpn.state});
 h('stopVpn',()=>{routeGenBump('direct','direct');
  ST.vpnGlobal={on:false,proxy:(ST.vpnGlobal||{}).proxy||''};
  applyGlobalProxy();return 'ok';});
 h('checkIp',b=>{if(b)ST.ip.before=String(b);checkIp();return 'ok';});
 h('proxy',(a,p)=>{p=String(p||'').trim();a=String(a);
  if(p&&!validProxy(p)){ST.proxies[a]=p;ST.blockedProxies[a]=true;saveState();
   applyRoute(session.fromPartition('persist:'+a),a);return 'blocked'}
  delete ST.blockedProxies[a];
  if(p)ST.proxies[a]=p;else delete ST.proxies[a];saveState();
  applyRoute(session.fromPartition('persist:'+a),a);return 'ok';});
}
// Menu Edit/View TIDAK memakai role bawaan: role itu menargetkan
// webContents jendela (kosong, tertutup view), bukan tab aktif.
// Klik/akselerator diarahkan eksplisit ke webContents tab aktif.
function menu(){const mac=process.platform==='darwin';
 const withWc=fn=>()=>{const wc=activeWc();if(wc&&!wc.isDestroyed())fn(wc);};
 const closeWin={label:'Tutup Jendela / Close Window',accelerator:'Shift+CmdOrCtrl+W',
  click:()=>{const w=BrowserWindow.getFocusedWindow();if(w)w.close();}};
 Menu.setApplicationMenu(Menu.buildFromTemplate([...(mac?[{role:'appMenu'}]:[]),
 {label:'File',submenu:mac?[closeWin]:[{role:'quit'}]},
 {label:'Edit',submenu:[
  {label:'Undo',accelerator:'CmdOrCtrl+Z',click:withWc(wc=>wc.undo())},
  {label:'Redo',accelerator:mac?'Shift+CmdOrCtrl+Z':'Ctrl+Y',click:withWc(wc=>wc.redo())},
  {type:'separator'},
  {label:'Cut',accelerator:'CmdOrCtrl+X',click:withWc(wc=>wc.cut())},
  {label:'Copy',accelerator:'CmdOrCtrl+C',click:withWc(wc=>wc.copy())},
  {label:'Paste',accelerator:'CmdOrCtrl+V',click:withWc(wc=>wc.paste())},
  ...(mac?[{label:'Paste and Match Style',accelerator:'Shift+Option+Cmd+V',
   click:withWc(wc=>wc.pasteAndMatchStyle())}]:[]),
  {label:'Select All',accelerator:'CmdOrCtrl+A',click:withWc(wc=>wc.selectAll())}]},
 {label:'View',submenu:[
  {label:'Reload',accelerator:'CmdOrCtrl+R',click:withWc(wc=>wc.reload())},
  {label:'Force Reload',accelerator:'Shift+CmdOrCtrl+R',click:withWc(wc=>wc.reloadIgnoringCache())},
  {type:'separator'},
  {label:'Actual Size',accelerator:'CmdOrCtrl+0',click:withWc(wc=>wc.setZoomLevel(0))},
  {label:'Zoom In',accelerator:'CmdOrCtrl+Plus',click:withWc(wc=>wc.setZoomLevel(wc.getZoomLevel()+0.5))},
  {label:'Zoom In',accelerator:'CmdOrCtrl+=',visible:false,click:withWc(wc=>wc.setZoomLevel(wc.getZoomLevel()+0.5))},
  {label:'Zoom Out',accelerator:'CmdOrCtrl+-',click:withWc(wc=>wc.setZoomLevel(wc.getZoomLevel()-0.5))},
  {type:'separator'},
  {label:'Toggle Developer Tools',accelerator:mac?'Alt+Cmd+I':'Ctrl+Shift+I',
   click:withWc(wc=>wc.toggleDevTools())},
  {type:'separator'},{role:'togglefullscreen'}]},
 {label:'Window',submenu:[
  {role:'minimize'},...(mac?[{role:'zoom'}]:[]),{type:'separator'},
  {label:'Tab Berikutnya / Next Tab',accelerator:'Ctrl+Tab',click:()=>cycleTab(1)},
  {label:'Tab Sebelumnya / Previous Tab',accelerator:'Ctrl+Shift+Tab',click:()=>cycleTab(-1)},
  {label:'Tutup Tab Akun / Close Account Tab',accelerator:'CmdOrCtrl+W',
   click:()=>{if(activeTabId!=='home')closeTab(activeTabId);}},
  ...(mac?[]:[{type:'separator'},closeWin])]},
 {label:'Help',submenu:[{label:'GitHub',click:()=>shell.openExternal('https://github.com/looperid/muse-team-hub')},
 {label:'Tentang / About v0.7.1',enabled:false}]}]));}
// Jendela utama: tab bar (44px) di atas, view aktif di bawahnya.
// webContents bawaan jendela tidak dipakai (tertutup view).
function createMain(){
 mainWin=new BrowserWindow({width:1200,height:850,title:'Muse Team Hub',
  webPreferences:{contextIsolation:true,nodeIntegration:false,sandbox:true}});
 mainWin.webContents.setWindowOpenHandler(()=>({action:'deny'}));
 homeView=new WebContentsView({webPreferences:{preload:path.join(__dirname,'preload.js'),contextIsolation:true,nodeIntegration:false,sandbox:true}});
 tabBarView=new WebContentsView({webPreferences:{preload:path.join(__dirname,'preload.js'),contextIsolation:true,nodeIntegration:false,sandbox:true}});
 mainWin.contentView.addChildView(homeView);
 mainWin.contentView.addChildView(tabBarView); // tab bar paling atas
 activeTabId='home';
 attachRendererRecovery(homeView,'main-ui','');attachContextMenu(homeView);attachOpen(homeView);
 attachRendererRecovery(tabBarView,'tab-bar','');attachContextMenu(tabBarView);
 tabBarView.webContents.on('did-finish-load',()=>renderTabs());
 homeView.webContents.loadFile(path.join(__dirname,'web','index.html'))
  .catch(()=>setTimeout(()=>recoverInternal('main-ui'),2000));
 loadTabBar().catch(()=>{});
 layoutViews();activateTab('home');
 const relayout=()=>layoutViews();
 ['resize','maximize','unmaximize','enter-full-screen','leave-full-screen']
  .forEach(ev=>mainWin.on(ev,relayout));
 mainWin.on('closed',()=>{mainWin=null;homeView=null;tabBarView=null;
  accountTabs.clear();activeTabId='home';});}
app.whenReady().then(()=>{loadState();for(const t of (ST.accountTabs||[])){if(t&&t.id&&!(ST.closedTabs||[]).includes(t.id))accountTabs.set(t.id,{view:null,title:t.title||'',lastUsed:0,url:t.url||'https://muse.ai',recovery:null});}configureSession(session.defaultSession);applyGlobalProxy();ipc();menu();createMain();
 Object.keys(ST.schedules).forEach(armSchedule);
 app.on('activate',()=>{if(!mainWin||mainWin.isDestroyed())createMain();
  else{mainWin.show();mainWin.focus();}});});
app.on('window-all-closed',()=>{if(process.platform!=='darwin')app.quit();});
module.exports={openAccount};
