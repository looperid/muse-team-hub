// Muse Team Hub Electron v0.4.6 — orisinal Nova-Winova.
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
const PROBE_JS=`(()=>{const t=document.body?document.body.innerText:'';const url=location.href;
 const composer=document.querySelector('[contenteditable="true"],textarea');
 const loginBtn=/masuk|sign in|log in/i.test(t.slice(0,3000));
 const imgs=[...document.images].filter(i=>i.width>=24&&i.width<=96&&i.height>=24&&i.height<=96);
 const avatar=imgs.length?imgs[0].src:'';
 const m=t.match(/(?:usage|kuota|quota|token)[^%]{0,80}?(\d{1,3})\s*%/i)||t.match(/(\d{1,3})\s*%\s*(?:used|terpakai)/i);
 const plan=(t.match(/\b(Free|Pro|Max|Team|Enterprise)\b/)||[])[1]||'';
 const btns=[...document.querySelectorAll('button')].map(b=>b.innerText.trim()).filter(x=>/izinkan|allow|setuju|approve|tolak|deny|reject/i.test(x));
 const pick=re=>{const mm=t.match(re);if(!mm)return null;let v=+mm[1];if(/sisa|remaining|left/i.test(mm[0]))v=100-v;return v};
 const weeklyPct=pick(/(?:mingguan|weekly|gratis|free)[^%]{0,80}?(\d{1,3})\s*%/i);
 const redeemPct=pick(/(?:redeem|kredit|credit|bonus)[^%]{0,80}?(\d{1,3})\s*%/i);
 const lines=t.split('\n');
 const lineOf=re=>{const l=lines.find(x=>re.test(x));return l?l.trim().slice(0,120):''};
 const weeklyText=lineOf(/mingguan|weekly|gratis|free/i);
 const redeemText=lineOf(/redeem|kredit|credit|bonus/i);
 let weeklyResetText='',weeklyResetAt=null;
 const monthMap={jan:0,januari:0,january:0,feb:1,februari:1,february:1,mar:2,maret:2,march:2,apr:3,april:3,mei:4,may:4,jun:5,juni:5,june:5,jul:6,juli:6,july:6,agu:7,ags:7,agustus:7,aug:7,august:7,sep:8,september:8,okt:9,oktober:9,oct:9,october:9,nov:10,november:10,des:11,desember:11,dec:11,december:11};
 const resetEpoch=text=>{const now=new Date(),low=text.toLowerCase();let mm;
  const timeM=low.match(/(\d{1,2})[:.](\d{2})\s*(am|pm|wib|wita|wit)?/);
  let hh=timeM?parseInt(timeM[1],10):0;const mi=timeM?parseInt(timeM[2],10):0;
  if(timeM&&timeM[3]==='pm'&&hh<12)hh+=12;
  if(timeM&&timeM[3]==='am'&&hh===12)hh=0;
  const mk=(y,mo,d)=>{const dt=new Date(y||now.getFullYear(),mo,d,hh,mi,0,0);
   if(!y&&dt.getTime()<now.getTime()-86400000)dt.setFullYear(now.getFullYear()+1);
   return dt.getTime();};
  if(mm=low.match(/(20\d{2})-(\d{1,2})-(\d{1,2})/))return mk(+mm[1],+mm[2]-1,+mm[3]);
  if((mm=low.match(/(\d{1,2})\s+([a-z]+)\s+(20\d{2})/))&&monthMap[mm[2]]!=null)return mk(+mm[3],monthMap[mm[2]],+mm[1]);
  if((mm=low.match(/([a-z]+)\s+(\d{1,2})(?:st|nd|rd|th)?,?\s+(20\d{2})/))&&monthMap[mm[1]]!=null)return mk(+mm[3],monthMap[mm[1]],+mm[2]);
  if(mm=low.match(/(\d{1,2})[\/](\d{1,2})(?:[\/](20\d{2}))?/))return mk(mm[3]?+mm[3]:0,+mm[2]-1,+mm[1]);
  if((mm=low.match(/(\d{1,2})\s+([a-z]+)(?!\s+20\d{2})/))&&monthMap[mm[2]]!=null)return mk(0,monthMap[mm[2]],+mm[1]);
  if((mm=low.match(/(?:in|dalam)\s+(\d+)\s*(days?|hari)/))||(mm=low.match(/(\d+)\s*(days?|hari)\s*(?:left|lagi|remaining)/)))
   return now.getTime()+parseInt(mm[1],10)*86400000;
  if((mm=low.match(/(?:in|dalam)\s+(\d+)\s*(hours?|jam)/))||(mm=low.match(/(\d+)\s*(hours?|jam)\s*(?:left|lagi|remaining)/)))
   return now.getTime()+parseInt(mm[1],10)*3600000;
  if(/tomorrow|besok/.test(low))return new Date(now.getFullYear(),now.getMonth(),now.getDate()+1,hh,mi).getTime();
  return null;};
 for(let i=0;i<lines.length;i++){
  const ctx=((lines[i-1]||'')+' '+(lines[i]||'')+' '+(lines[i+1]||'')).trim();
  if(!/reset|renews?|renewal|refresh(?:es)?|diperbarui|berakhir|mulai lagi/i.test(ctx))continue;
  if(!/mingguan|weekly|free|gratis|token|limit|kuota|quota|usage/i.test(ctx))continue;
  weeklyResetText=ctx.replace(/\s+/g,' ').slice(0,180);
  weeklyResetAt=resetEpoch(ctx);break;}
 return {loggedIn:!!composer&&!loginBtn,avatar,quotaPct:m?+m[1]:null,
  quotaText:m?m[0]:'belum terbaca',weeklyPct,weeklyText,redeemPct,redeemText,
  weeklyResetText,weeklyResetAt,plan,decisions:btns,url};})()`;
async function probe(id,win){try{const r=await win.webContents.executeJavaScript(PROBE_JS);
 ST.probes[id]={loggedIn:r.loggedIn,quotaPct:r.quotaPct,quotaText:r.quotaText,weeklyPct:r.weeklyPct,weeklyText:r.weeklyText||'',redeemPct:r.redeemPct,redeemText:r.redeemText||'',weeklyResetText:r.weeklyResetText||'',weeklyResetAt:r.weeklyResetAt||null,avatar:r.avatar,plan:r.plan,ts:Date.now()};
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
   if(win&&!win.isDestroyed())await probe(id,win);
   await new Promise(r=>setTimeout(r,700));
  }
 }finally{
  ST.tokenProbe={running:false,current:'',done:canon.length,total:canon.length,
   startedAt,finishedAt:Date.now()};
  saveState();
 }
 return 'ok';}
function ipc(){const h=(ch,fn)=>ipcMain.on('team:'+ch,(e,...a)=>{e.returnValue=fn(...a);});
 h('state',()=>JSON.stringify(ST));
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
 {label:'Tentang / About v0.4.6',enabled:false}]}]));}
function createMain(){mainWin=new BrowserWindow({width:1200,height:850,title:'Muse Team Hub',
 webPreferences:{preload:path.join(__dirname,'preload.js'),contextIsolation:true,nodeIntegration:false,sandbox:true}});
 attachOpen(mainWin);mainWin.loadFile(path.join(__dirname,'web','index.html'));}
app.whenReady().then(()=>{loadState();configureSession(session.defaultSession);if(ST.vpnGlobal&&ST.vpnGlobal.on)applyGlobalProxy();ipc();menu();createMain();
 Object.keys(ST.schedules).forEach(armSchedule);
 app.on('activate',()=>{if(BrowserWindow.getAllWindows().length===0)createMain();});});
app.on('window-all-closed',()=>{if(process.platform!=='darwin')app.quit();});
module.exports={openAccount};
