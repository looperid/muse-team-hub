// Aurelia-inspired principles, original implementation. No cookie import,
// no plaintext secrets, no auto-login. Run: node tests/aurelia.test.js
const fs=require('fs'),path=require('path'),assert=require('assert');
const R=path.join(__dirname,'..');
const copies=['web/index.html','android/app/src/main/assets/web/index.html','windows/web/index.html','apple/macos/web/index.html','apple/ios/MuseTeam/web/index.html'];
const html=fs.readFileSync(path.join(R,copies[0]),'utf8');
copies.forEach(c=>assert.strictEqual(fs.readFileSync(path.join(R,c),'utf8'),html,c+' out of sync'));
['hubFav','bulkCreateAccounts','bulkApplyVisible',"h.filter=='fav'",'a.category','sleep:true'].forEach(x=>assert(html.includes(x),x));
assert(!/bulkCreateAccounts[\s\S]{0,900}(cookie|password|kata sandi akun)/i.test(html.replace(/tanpa kata sandi, cookie|No login\/cookies\/passwords|no passwords, cookies/g,'')),'bulk must not handle credentials');
// existing fail-closed proxy + blob registry remain
const kt=fs.readFileSync(path.join(R,'android/app/src/main/java/id/nova/museteam/AccountActivity.kt'),'utf8');
assert(kt.includes('fail-closed')&&kt.includes('blobs.set'));
const main=fs.readFileSync(path.join(R,'windows/main.js'),'utf8');
assert(main.includes('DEAD_PROXY')&&main.includes('blockedProxies'));
console.log('aurelia: all tests passed');
