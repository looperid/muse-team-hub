// v0.7.4 tab semua agen Windows/macOS sejak aplikasi dibuka.
const fs=require('fs'),path=require('path'),assert=require('assert');
const R=path.join(__dirname,'..');const read=p=>fs.readFileSync(path.join(R,p),'utf8');
const copies=['web/index.html','android/app/src/main/assets/web/index.html','windows/web/index.html','apple/macos/web/index.html','apple/ios/MuseTeam/web/index.html'];
const html=read(copies[0]);copies.forEach(c=>assert.strictEqual(read(c),html,c));
assert(html.includes("APP_VER='0.7.4'"));
assert(html.includes('d.syncAccountTabs(j)'),'UI syncs to desktop bridge');
for(const p of ['windows/main.js','apple/macos/main.js']){
 const m=read(p);
 assert(m.includes('registerAccountTabs')&&m.includes("h('syncAccountTabs'"),p);
 assert(m.includes('ST.accountTabs')&&m.includes('ST.closedTabs'),p+' persist');
 assert(m.includes('setInterval(function(){try{render(teamNative.tabsState())}'),p+' poll');
 assert(m.includes('e.name||e.title'),p+' agent name title');
}
assert.strictEqual(read('windows/main.js'),read('apple/macos/main.js'));
assert(read('windows/preload.js').includes('syncAccountTabs'));
assert(read('android/app/build.gradle').includes("versionCode 51;versionName '0.7.4'"));
console.log('windows-tabs v0.7.4: all tests passed');
