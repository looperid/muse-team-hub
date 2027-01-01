// v0.7.5 preload panel akun: HANYA unduhan blob berpotongan.
// Tanpa akses teamNative/Node; main memvalidasi origin muse.ai,
// dialog simpan Nova, ukuran potongan, dan total byte.
const {contextBridge,ipcRenderer}=require('electron');
contextBridge.exposeInMainWorld('mtDownload',{
 prepare:()=>ipcRenderer.invoke('team:blobPrepare'),
 begin:(id,name,mime,size)=>ipcRenderer.invoke('team:blobBegin',id,name,mime,size),
 chunk:(id,buf)=>ipcRenderer.invoke('team:blobChunk',id,buf),
 finish:(id,ok,detail)=>ipcRenderer.invoke('team:blobFinish',id,ok,detail)});
