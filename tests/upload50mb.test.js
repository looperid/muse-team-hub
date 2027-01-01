// v0.7.5 upload >50 MB: pecah File.slice <45 MiB + manifest.
// Run: node tests/upload50mb.test.js
const fs=require('fs'),path=require('path'),assert=require('assert'),crypto=require('crypto');
const R=path.join(__dirname,'..');const read=p=>fs.readFileSync(path.join(R,p),'utf8');
for(const p of ['android/app/src/main/java/id/nova/museteam/AccountActivity.kt',
 'windows/main.js','apple/macos/main.js','apple/ios/MuseTeam/ContentView.swift']){
 const s=read(p);
 assert(s.includes('__mtUploadSplit'),p+' hook upload');
 assert(s.includes('LIMIT=47185920'),p+' batas 45 MiB');
 assert(s.includes("'.part'")||s.includes('".part"')||s.includes('.part'),p+' nama bagian');
 assert(s.includes('.manifest.txt'),p+' manifest');
 assert(s.includes('mt-upbar'),p+' indikator progres');
 assert(!s.includes('readAsDataURL(f)')||p.includes('ContentView'),p);
}
assert.strictEqual(read('windows/main.js'),read('apple/macos/main.js'),'desktop sync');
const ui=['web/index.html','windows/web/index.html','apple/macos/web/index.html',
 'android/app/src/main/assets/web/index.html','apple/ios/MuseTeam/web/index.html'].map(read);
ui.forEach(s=>assert.strictEqual(s,ui[0],'5 salinan UI sinkron'));
assert(ui[0].includes('Upload berkas >50 MB'));
// Simulasi berkas 120 MB: 3 bagian <45 MiB, gabungan hash utuh,
// tanpa memuat utuh (slice per bagian saja).
(async()=>{
 const LIMIT=47185920,size=120*1024*1024,src=crypto.randomBytes(size);
 const file=new File([src],'video.mp4',{type:'video/mp4'});
 const n=Math.ceil(file.size/LIMIT);assert.strictEqual(n,3);
 const hash=crypto.createHash('sha256');let total=0;
 for(let i=0;i<n;i++){
  const part=file.slice(i*LIMIT,(i+1)*LIMIT,'application/octet-stream');
  assert(part.size<=LIMIT&&part.size<50*1000*1000,'bagian di bawah batas 50 MB');
  hash.update(Buffer.from(await part.arrayBuffer()));total+=part.size;}
 assert.strictEqual(total,size);
 assert.strictEqual(hash.digest('hex'),
  crypto.createHash('sha256').update(src).digest('hex'));
 console.log('upload-50mb v0.7.5: all tests passed (simulasi 120 MB -> '+n+' bagian)');
})().catch(e=>{console.error(e);process.exit(1);});
