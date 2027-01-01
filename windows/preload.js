const {contextBridge,ipcRenderer}=require('electron');
const call=(ch,...a)=>ipcRenderer.sendSync('team:'+ch,...a);
contextBridge.exposeInMainWorld('teamNative',{
 getNativeState:()=>call('state'), copyText:t=>call('copyText',t), pasteText:()=>call('pasteText'), wakeAll:j=>call('wakeAll',j),
 probeTokens:j=>call('probeTokens',j),
 enqueueSend:(a,t,k)=>call('enqueue',a,t,k), scheduleSend:(i,e,a,t)=>call('schedule',i,e,a,t),
 cancelSchedule:i=>call('cancelSchedule',i), decide:(i,c)=>call('decide',i,c),
 startVpn:(c,t)=>call('startVpn',c,t), stopVpn:()=>call('stopVpn'), checkIp:b=>call('checkIp',b||''),
 setAccountProxy:(a,p)=>call('proxy',a,p), setGlobalProxy:p=>call('globalProxy',p),
 blockRoute:()=>call('blockRoute'),
 collectSessions:j=>ipcRenderer.invoke('team:collectSessions',j),
 restoreSessions:j=>ipcRenderer.invoke('team:restoreSessions',j),
 notify:(title,body)=>call('notify',title,body),
 diagnostics:()=>call('diagnostics'),
 downloadUpdate:(url,name,sha)=>ipcRenderer.invoke('team:downloadUpdate',url,name,sha),
 tabsState:()=>call('tabsState'), syncAccountTabs:j=>call('syncAccountTabs',j), tabSelect:id=>call('tabSelect',id),
 tabClose:id=>call('tabClose',id)});
ipcRenderer.on('team:event',(_e,json)=>{if(window.__nativeEvent)window.__nativeEvent(json)});
ipcRenderer.on('team:tabs',(_e,json)=>{if(window.__tabsEvent)window.__tabsEvent(json)});
