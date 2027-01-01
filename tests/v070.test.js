// v0.7.2: Muse Deck 0.5.5 principles + catalog 2027-01-01 + per-agent
// skill version markers. No auto-approve, no cookie import.
// Run: node tests/v070.test.js
const fs=require('fs'),path=require('path'),assert=require('assert');
const R=path.join(__dirname,'..');
const copies=['web/index.html','android/app/src/main/assets/web/index.html','windows/web/index.html','apple/macos/web/index.html','apple/ios/MuseTeam/web/index.html'];
const html=fs.readFileSync(path.join(R,copies[0]),'utf8');
copies.forEach(c=>assert.strictEqual(fs.readFileSync(path.join(R,c),'utf8'),html,c+' out of sync'));
assert(/APP_VER='0\.7\.[0-9]+'/.test(html));
// no public phone in footer
assert(!/Nova Teddy C \(0/.test(html),'phone must not be in public footer');
// catalog additions
['mesin-gis-aman','loop-foto-bangunan-3d','manifest-lisensi-aset','keep-alive-opt-in-jujur','editor-video-lokal-aman','bedah-video-referensi-nova'].forEach(n=>assert(html.includes(n),n));
assert((html.match(/ver:'2027-01-01'/g)||[]).length>=24,'24 new catalog entries');
// per-agent version markers
['skillState','skillOutdated','outdatedPairs','pickSkillOutdatedMissing','onVer','__outdated'].forEach(x=>assert(html.includes(x),x));
// state logic simulation
const skillState=(k,a)=>!(k.on||[]).includes(a)?'missing':((k.onVer||{})[a]>=(k.ver||'')?'current':'outdated');
assert.strictEqual(skillState({ver:'2027-01-01',on:[1],onVer:{1:'2026-12-28'}},1),'outdated');
assert.strictEqual(skillState({ver:'2027-01-01',on:[1],onVer:{1:'2027-01-01'}},1),'current');
assert.strictEqual(skillState({ver:'2027-01-01',on:[],onVer:{}},1),'missing');
// keep-alive opt-in, no auto-approve
assert(html.includes('setKeepAlive')&&html.includes('S.keepAlive??=false'));
const ka=fs.readFileSync(path.join(R,'android/app/src/main/java/id/nova/museteam/KeepAliveService.kt'),'utf8');
assert(ka.includes('ACTION_STOP')&&ka.includes('tanpa auto-approve'));
const manifest=fs.readFileSync(path.join(R,'android/app/src/main/AndroidManifest.xml'),'utf8');
assert(manifest.includes('FOREGROUND_SERVICE_SPECIAL_USE')&&manifest.includes('KeepAliveService'));
// waiting re-proof: disabled buttons filtered in probe (Android + desktop)
const kt=fs.readFileSync(path.join(R,'android/app/src/main/java/id/nova/museteam/NativeState.kt'),'utf8');
assert(kt.includes("!b.disabled"));
const main=fs.readFileSync(path.join(R,'windows/main.js'),'utf8');
assert(main.includes("!b.disabled"));
// download fail-closed gate
const acc=fs.readFileSync(path.join(R,'android/app/src/main/java/id/nova/museteam/AccountActivity.kt'),'utf8');
assert(acc.includes('downloadBlockedByRoute')&&acc.includes('route-gate'));
// import rollback + tour side card
assert(html.includes('museteam-backup-preimport')&&html.includes('importRollback'));
assert(html.includes('justify-content:flex-end')&&html.includes('pointer-events:none'));
console.log('v0.7.2: all tests passed');
