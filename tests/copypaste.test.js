// v0.7.3 copy-paste dua arah + seleksi teks chat agen semua platform.
// Run: node tests/copypaste.test.js
const fs=require('fs'),path=require('path'),assert=require('assert');
const R=path.join(__dirname,'..');
const read=p=>fs.readFileSync(path.join(R,p),'utf8');
const copies=['web/index.html','android/app/src/main/assets/web/index.html',
 'windows/web/index.html','apple/macos/web/index.html',
 'apple/ios/MuseTeam/web/index.html'];
const html=read(copies[0]);
copies.forEach(c=>assert.strictEqual(read(c),html,c+' out of sync'));
assert(html.includes("APP_VER='0.7.5'"));
// UI bersama: seleksi isi/chat + helper clipboard + tombol salin/tempel
assert(html.includes('-webkit-user-select:text')&&html.includes('.bub{cursor:text}'));
assert(html.includes('window.copyText=')&&html.includes('window.copyChat='));
assert(html.includes("pasteInto('ct')")&&html.includes('copyChat(${i})'));
// hanya helper yang boleh memakai Clipboard API langsung
assert.strictEqual((html.match(/navigator\.clipboard\.writeText/g)||[]).length,2);
// Android: menu unduhan tidak lagi menimpa tekan-lama teks
const acc=read('android/app/src/main/java/id/nova/museteam/AccountActivity.kt');
assert(!acc.includes('registerForContextMenu(view)'),'global context menu must stay gone');
assert(acc.includes('setOnLongClickListener')&&acc.includes('showDownloadMenu'));
assert(acc.includes('installSelectionCss')&&acc.includes('downloadAtLastTouch'));
const mainKt=read('android/app/src/main/java/id/nova/museteam/MainActivity.kt');
assert(mainKt.includes('fun copyText')&&mainKt.includes('fun pasteText'));
assert(mainKt.includes('ClipboardManager'));
// Electron Windows/macOS identik: klik-kanan + izin clipboard tepercaya
const win=read('windows/main.js'),mac=read('apple/macos/main.js');
assert.strictEqual(win,mac,'desktop main.js out of sync');
assert(win.includes("wc.on('context-menu'")&&win.includes('attachContextMenu(view)'));
assert(win.includes('clipboard-read')&&win.includes('setPermissionCheckHandler'));
assert(win.includes("h('copyText'")&&win.includes("h('pasteText'"));
assert.strictEqual(read('windows/preload.js'),read('apple/macos/preload.js'));
assert(read('windows/preload.js').includes('copyText'));
// iOS: seleksi WKWebView + UIPasteboard bridge
const ios=read('apple/ios/MuseTeam/ContentView.swift');
assert(ios.includes('addSelectionScript(cfg)')&&ios.includes('UIPasteboard.general'));
assert(ios.includes('action == "copyText"')&&ios.includes('action == "pasteText"'));
// versi platform
assert(read('android/app/build.gradle').includes("versionCode 52;versionName '0.7.5'"));
assert(read('windows/package.json').includes('"version": "0.7.5"'));
assert(read('apple/macos/package.json').includes('"version": "0.7.5"'));
console.log('copy-paste v0.7.3: all tests passed');
