// Muse Team Hub Electron v0.4.1 — orisinal Nova-Winova.
// Panel akun session partition persisten; probe/antrean/jadwal/keputusan
// hanya berjalan atas tindakan pengguna di UI (kirim selalu konfirmasi UI).
const {app,BrowserWindow,Menu,session,shell,dialog,ipcMain,Notification}=require('electron');
const path=require('path'),fs=require('fs'),https=require('https');
const accountWindows=new Map(); let mainWin=null;
let ST={probes:{},downloads:[],decisions:[],queue:[],vpn:{state:'mati',detail:'Tunnel sistem tidak dibundel di Electron; pakai VPN sistem/proxy per akun.'},ip:{before:'',after:''},proxies:{},schedules:{},vpnGlobal:{on:false,proxy:''}};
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
const PROBE_JS=`(()=>{const t=document.body?document.body.innerText:'';const url=location.href;
 const composer=document.querySelector('[contenteditable="true"],textarea');
 const loginBtn=/masuk|sign in|log in/i.test(t.slice(0,3000));
 const imgs=[...document.images].filter(i=>i.width>=24&&i.width<=96&&i.height>=24&&i.height<=96);
 const avatar=imgs.length?imgs[0].src:'';
 const m=t.match(/(?:usage|kuota|quota|token)[^%]{0,80}?(\d{1,3})\s*%/i)||t.match(/(\d{1,3})\s*%\s*(?:used|terpakai)/i);
 const plan=(t.match(/\b(Free|Pro|Max|Team|Enterprise)\b/)||[])[1]||'';
 const btns=[...document.querySelectorAll('button')].map(b=>b.innerText.trim()).filter(x=>/izinkan|allow|setuju|approve|tolak|deny|reject/i.test(x));
 const pick=re=>{const mm=t.match(re);if(!mm)return null;let v=+mm[1];if(/sisa|remaining|left/i.test(mm[0]))v=100-v;return v};const weeklyPct=pick(/(?:mingguan|weekly|gratis|free)[^%]{0,80}?(\d{1,3})\s*%/i);const redeemPct=pick(/(?:redeem|kredit|credit|bonus)[^%]{0,80}?(\d{1,3})\s*%/i);return {loggedIn:!!composer&&!loginBtn,avatar,quotaPct:m?+m[1]:null,quotaText:m?m[0]:'belum terbaca',weeklyPct,redeemPct,plan,decisions:btns,url};})()`;
async function probe(id,win){try{const r=await win.webContents.executeJavaScript(PROBE_JS);
 ST.probes[id]={loggedIn:r.loggedIn,quotaPct:r.quotaPct,quotaText:r.quotaText,weeklyPct:r.weeklyPct,redeemPct:r.redeemPct,avatar:r.avatar,plan:r.plan,ts:Date.now()};
 (r.decisions||[]).forEach((txt,i)=>{const did=id+'-'+txt;if(!ST.decisions.find(d=>d.id===did))
  ST.decisions.unshift({id:did,accountId:id,text:txt,ts:Date.now(),status:'menunggu'});});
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
function openAccount(accountId,url){
 let id=String(accountId||'utama').replace(/[^A-Za-z0-9_-]/g,'-'); if(!id.startsWith('akun-'))id='akun-'+id;
 const ex=accountWindows.get(id); if(ex&&!ex.isDestroyed()){ex.focus();probe(id,ex);return ex;}
 const ses=session.fromPartition('persist:'+id); configureSession(ses,id);
 applyRoute(ses,id);
 const win=new BrowserWindow({width:1100,height:800,title:'Muse Team — '+id,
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
function attachOpen(win,accountId){win.webContents.setWindowOpenHandler(({url,frameName})=>{
 if(/^https:\/\/muse\.ai(\/|$)/.test(url)&&!accountId){const frag=url.split('#')[1]||'';
  openAccount(frameName&&frameName!=='_blank'?frameName:(frag.startsWith('akun-')?frag:'akun-utama'),url.split('#')[0]);}
 else if(accountId&&/^https?:\/\//.test(url))openPopup(accountId,url);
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
function ipc(){const h=(ch,fn)=>ipcMain.on('team:'+ch,(e,...a)=>{e.returnValue=fn(...a);});
 h('state',()=>JSON.stringify(ST));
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
 {label:'Tentang / About v0.4.1',enabled:false}]}]));}
function createMain(){mainWin=new BrowserWindow({width:1200,height:850,title:'Muse Team Hub',
 webPreferences:{preload:path.join(__dirname,'preload.js'),contextIsolation:true,nodeIntegration:false,sandbox:true}});
 attachOpen(mainWin);mainWin.loadFile(path.join(__dirname,'web','index.html'));}
app.whenReady().then(()=>{loadState();configureSession(session.defaultSession);if(ST.vpnGlobal&&ST.vpnGlobal.on)applyGlobalProxy();ipc();menu();createMain();
 Object.keys(ST.schedules).forEach(armSchedule);
 app.on('activate',()=>{if(BrowserWindow.getAllWindows().length===0)createMain();});});
app.on('window-all-closed',()=>{if(process.platform!=='darwin')app.quit();});
module.exports={openAccount};
