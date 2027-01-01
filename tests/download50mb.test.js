// v0.7.5 unduh video >50 MB: slice kecil + ack/backpressure.
// Run: node tests/download50mb.test.js
const fs=require('fs'),path=require('path'),assert=require('assert'),crypto=require('crypto');
const R=path.join(__dirname,'..');const read=p=>fs.readFileSync(path.join(R,p),'utf8');
const acc=read('android/app/src/main/java/id/nova/museteam/AccountActivity.kt');
assert(acc.includes('blob.slice(i,i+196608).arrayBuffer()'),'android slice 192KB');
assert(!acc.includes('blob.stream().getReader()'),'reader chunk tak terkendali harus hilang');
assert(acc.includes('downloadChunk(id,btoa(bin))===false'),'ack android');
assert(acc.includes('fun downloadChunk(id: String, base64: String): Boolean'));
assert(acc.includes('cacheDir.usableSpace'),'cek ruang awal');
assert(acc.includes('total>268435456'),'registry blob dibatasi byte');
assert(acc.includes('Downloader.saveExistingFile('));
const dl=read('android/app/src/main/java/id/nova/museteam/Downloader.kt');
assert(dl.includes('fun saveExistingFile')&&dl.includes('private fun finalize'));
const win=read('windows/main.js'),mac=read('apple/macos/main.js');
assert.strictEqual(win,mac,'desktop main sync');
assert(win.includes('account-preload.js')&&win.includes('blob.slice(i,i+262144)'));
assert(win.includes("ipcMain.handle('team:blobChunk'")&&win.includes('b.length>524288'));
assert(win.includes('item.pause()')&&win.includes('item.resume()'));
assert.strictEqual(read('windows/account-preload.js'),read('apple/macos/account-preload.js'));
assert(win.includes('team:blobPrepare')&&win.includes('Menyiapkan unduhan'));
assert(read('windows/account-preload.js').includes('prepare'));
assert(read('windows/package.json').includes('account-preload.js'));
assert(read('web/index.html').includes("APP_VER='0.7.5'"));
assert(read('android/app/build.gradle').includes("versionCode 52;versionName '0.7.5'"));
// Simulasi logika slice+ack untuk blob 60 MB: tidak ada potongan
// >256 KB, urutan byte utuh (hash sama), ack tiap potongan.
(async()=>{
 const size=60*1024*1024,src=crypto.randomBytes(size);
 const blob=new Blob([src]);let off=0,acks=0;const hash=crypto.createHash('sha256');
 for(let i=0;i<blob.size;i+=262144){
  const buf=Buffer.from(await blob.slice(i,i+262144).arrayBuffer());
  assert(buf.length<=262144);hash.update(buf);off+=buf.length;acks++;}
 assert.strictEqual(off,size);assert(acks>200);
 assert.strictEqual(hash.digest('hex'),crypto.createHash('sha256').update(src).digest('hex'));
 console.log('download-50mb v0.7.5: all tests passed (simulasi 60 MB, '+acks+' potongan)');
})().catch(e=>{console.error(e);process.exit(1);});
