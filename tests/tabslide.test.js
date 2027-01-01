// v0.7.5 strip tab akun agen bisa digeser/slide kiri-kanan semua platform.
const fs=require('fs'),path=require('path'),assert=require('assert');
const R=path.join(__dirname,'..');const read=p=>fs.readFileSync(path.join(R,p),'utf8');
const copies=['web/index.html','android/app/src/main/assets/web/index.html','windows/web/index.html','apple/macos/web/index.html','apple/ios/MuseTeam/web/index.html'];
const html=read(copies[0]);copies.forEach(c=>assert.strictEqual(read(c),html,c));
assert(html.includes("APP_VER='0.7.5'")&&html.includes("{v:'0.7.5'"),'changelog 0.7.5');
// Windows/macOS: tab tidak menyusut, seret/roda/tombol geser, posisi dipertahankan
for(const p of ['windows/main.js','apple/macos/main.js']){
 const m=read(p);
 assert(m.includes('.tab{flex:0 0 auto'),'tab tidak menyusut '+p);
 assert(m.includes('id="prev"')&&m.includes('id="next"'),'tombol geser '+p);
 assert(m.includes("addEventListener('pointermove'")&&m.includes('suppressClick'),'seret strip '+p);
 assert(m.includes("addEventListener('wheel'"),'roda mouse '+p);
 assert(m.includes('if(json===lastJson)return'),'render polling tidak mereset geser '+p);
 assert(m.includes('bar.scrollLeft=keepLeft'),'posisi geser dipertahankan '+p);
 assert(m.includes('activeId!==lastActive'),'scroll aktif hanya saat pindah tab '+p);
}
assert.strictEqual(read('windows/main.js'),read('apple/macos/main.js'));
// Android: chip Beranda ujung kiri + posisi geser dipertahankan
const kt=read('android/app/src/main/java/id/nova/museteam/AccountActivity.kt');
assert(kt.includes('"⌂ Beranda"')&&kt.includes('setOnClickListener { goHome() }'),'chip Beranda Android');
assert(kt.includes('stripScrolledOnce')&&kt.includes('scrollTo(keepScrollX, 0)'),'posisi geser Android');
assert(kt.includes('isHorizontalFadingEdgeEnabled = true'),'fading edge Android');
// iOS: strip mengikuti tab aktif, chip tidak menyusut
const sw=read('apple/ios/MuseTeam/ContentView.swift');
assert(sw.includes('ScrollViewReader')&&sw.includes('proxy.scrollTo(id, anchor: .center)'),'iOS scroll ke tab aktif');
assert(sw.includes('.id("beranda")')&&sw.includes('.fixedSize()'),'iOS Beranda + chip tetap');
assert(read('android/app/build.gradle').includes("versionCode 52;versionName '0.7.5'"));
console.log('tab-slide v0.7.5: all tests passed');
