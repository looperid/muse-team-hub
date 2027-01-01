// v0.7.4 popup reaksi muse.ai tidak menutupi seleksi teks.
// Run: node tests/copywindow.test.js
const fs=require('fs'),path=require('path'),assert=require('assert');
const R=path.join(__dirname,'..');
const read=p=>fs.readFileSync(path.join(R,p),'utf8');
const acc=read('android/app/src/main/java/id/nova/museteam/AccountActivity.kt');
const ios=read('apple/ios/MuseTeam/ContentView.swift');
const win=read('windows/main.js'),mac=read('apple/macos/main.js');
assert.strictEqual(win,mac,'desktop main.js out of sync');
for(const [name,src] of [['android',acc],['ios',ios],['desktop',win]]){
  assert(src.includes('__mtSelWatch'),name+' selection watcher');
  assert(src.includes('mt-selecting'),name+' selecting class');
  assert(src.includes('selectionchange'),name+' selectionchange listener');
  assert(src.includes('MutationObserver'),name+' popup observer');
  assert(src.includes('data-mt-hidden')||src.includes('dataset.mtHidden'),name+' hide marker');
  // popup dikenali dari isi Reply+Copy, bukan menghapus elemen chat
  assert(src.includes('/Reply/')&&src.includes('/Copy/'),name+' popup heuristic');
  assert(!src.includes('.remove()'),name+' must not remove chat nodes');
  // seleksi teks v0.7.1 tetap
  assert(src.includes('-webkit-user-select:text'),name+' selection css kept');
}
// UI 5 salinan sinkron + versi
const copies=['web/index.html','android/app/src/main/assets/web/index.html',
 'windows/web/index.html','apple/macos/web/index.html',
 'apple/ios/MuseTeam/web/index.html'];
const html=read(copies[0]);
copies.forEach(c=>assert.strictEqual(read(c),html,c+' out of sync'));
assert(html.includes("APP_VER='0.7.4'"));
assert(read('android/app/build.gradle').includes("versionCode 51;versionName '0.7.4'"));
console.log('copy-window v0.7.4: all tests passed');
