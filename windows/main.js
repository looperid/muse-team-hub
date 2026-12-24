// Kerangka orisinal Muse Team (Windows, Electron).
// UI tim penuh dimuat dari web/index.html terpaket di dalam aplikasi.
// Tombol "buka panel" UI web memanggil window.open(muse.ai, 'akun-<id>'):
// setWindowOpenHandler membukanya sebagai BrowserWindow dengan session
// partition persisten per akun (cookie/storage terisolasi, login awet),
// semua panel aktif bersamaan tanpa batas 15 akun.
// Login manual oleh pengguna; tidak ada otomasi login/kirim/persetujuan.
// VPN: proxy per akun via session.setProxy; tunnel dari .conf/.ovpn impor
// pengguna butuh native helper. VPN tidak mengubah kuota akun.
const { app, BrowserWindow, Menu, session, shell, dialog } = require('electron');
const path = require('path');

const accountWindows = new Map();
// UA Electron bawaan memuat nama aplikasi/Electron sehingga login
// Google/Meta dapat menolaknya; pakai UA Chrome desktop modern.
function chromeUserAgent() {
  const chrome = process.versions.chrome || '131.0.0.0';
  const os = process.platform === 'darwin'
    ? 'Macintosh; Intel Mac OS X 10_15_7'
    : 'Windows NT 10.0; Win64; x64';
  return 'Mozilla/5.0 (' + os + ') AppleWebKit/537.36 (KHTML, like Gecko) Chrome/' +
    chrome + ' Safari/537.36';
}
function configureSession(ses) {
  ses.setUserAgent(chromeUserAgent());
  ses.setPermissionRequestHandler((_wc, permission, callback) => {
    callback(['notifications','media','geolocation','clipboard-sanitized-write']
      .includes(permission));
  });
  hookDownloads(ses);
}
// Ekspor/unduhan (blob JSON tim dsb.): tawarkan dialog simpan, bawaan folder
// Download; tanpa ini Electron mengunduh diam-diam tanpa umpan balik.
function hookDownloads(ses) {
  if (ses.__museDownloadsHooked) return;
  ses.__museDownloadsHooked = true;
  ses.on('will-download', (event, item) => {
    const win = BrowserWindow.getFocusedWindow();
    const target = dialog.showSaveDialogSync(win || undefined, {
      defaultPath: path.join(app.getPath('downloads'), item.getFilename()) });
    if (!target) { item.cancel(); return; }
    item.setSavePath(target);
    item.once('done', (e, state) => {
      if (win && !win.isDestroyed()) dialog.showMessageBox(win, {
        type: state === 'completed' ? 'info' : 'error',
        message: state === 'completed'
          ? 'Ekspor tersimpan / Export saved: ' + target
          : 'Ekspor gagal / Export failed' });
    });
  });
}


function errorPage(win, url) {
  const html = '<meta charset=utf-8><body style="font-family:sans-serif;padding:2em">' +
    '<h2>Gagal memuat muse.ai / Failed to load muse.ai</h2>' +
    '<p>Periksa koneksi internet, lalu coba lagi. / Check your connection and retry.</p>' +
    '<p><a href="' + url + '">Coba lagi / Retry</a></p></body>';
  win.loadURL('data:text/html;charset=utf-8,' + encodeURIComponent(html));
}

function openAccount(accountId, url) {
  const id = String(accountId || 'akun-utama').replace(/[^A-Za-z0-9_-]/g, '-');
  const existing = accountWindows.get(id);
  if (existing && !existing.isDestroyed()) { existing.focus(); return existing; }
  const ses = session.fromPartition('persist:' + id);
  configureSession(ses);
  const win = new BrowserWindow({ width: 1100, height: 800,
    title: 'Muse Team — ' + id, webPreferences: { session: ses, contextIsolation: true, nodeIntegration: false, sandbox: true } });
  accountWindows.set(id, win);
  win.on('closed', () => accountWindows.delete(id));
  win.webContents.on('did-start-loading', () => win.setTitle('Memuat muse.ai… — ' + id));
  win.webContents.on('did-stop-loading', () => win.setTitle('Muse Team — ' + id));
  win.webContents.on('did-fail-load', (_e, code, _desc, failedUrl, isMainFrame) => {
    if (isMainFrame && code !== -3) errorPage(win, failedUrl || url);
  });
  attachWindowOpenHandler(win, id);
  win.loadURL(url || 'https://muse.ai').catch(() => errorPage(win, url || 'https://muse.ai'));
  return win;
}

function openAccountPopup(accountId, url) {
  // Popup OAuth harus berbagi session partition akun yang sama. Membukanya
  // di browser sistem membuat cookie login tidak pernah kembali ke panel.
  const ses = session.fromPartition('persist:' + accountId);
  configureSession(ses);
  const popup = new BrowserWindow({ width: 900, height: 760,
    title: 'Masuk / Sign in — ' + accountId,
    webPreferences: { session: ses, contextIsolation: true,
      nodeIntegration: false, sandbox: true } });
  attachWindowOpenHandler(popup, accountId);
  popup.loadURL(url).catch(() => errorPage(popup, url));
  return popup;
}

function attachWindowOpenHandler(win, accountId) {
  win.webContents.setWindowOpenHandler(({ url, frameName }) => {
    if (/^https:\/\/muse\.ai(\/|$)/.test(url) && !accountId) {
      const frag = (url.split('#')[1] || '');
      const id = frameName && frameName !== '_blank' ? frameName
        : (frag.startsWith('akun-') ? frag : 'akun-utama');
      openAccount(id, url.split('#')[0]);
    } else if (accountId && /^https?:\/\//.test(url)) {
      openAccountPopup(accountId, url);
    } else if (/^https?:\/\//.test(url)) {
      shell.openExternal(url);
    }
    return { action: 'deny' };
  });
}

function buildMenu() {
  const isMac = process.platform === 'darwin';
  const template = [
    ...(isMac ? [{ role: 'appMenu' }] : []),
    { label: 'File', submenu: [isMac ? { role: 'close' } : { role: 'quit' }] },
    { role: 'editMenu' },
    { role: 'viewMenu' },
    { role: 'windowMenu' },
    { label: 'Help', submenu: [
      { label: 'Muse Team Hub di GitHub',
        click: () => shell.openExternal('https://github.com/looperid/muse-team-hub') },
      { label: 'Tentang / About v0.1.5', enabled: false }
    ] }
  ];
  Menu.setApplicationMenu(Menu.buildFromTemplate(template));
}

app.whenReady().then(() => {
  configureSession(session.defaultSession);
  buildMenu();
  const main = new BrowserWindow({ width: 1200, height: 850, title: 'Muse Team Hub' });
  attachWindowOpenHandler(main);
  main.loadFile(path.join(__dirname, 'web', 'index.html'));
  app.on('activate', () => {
    if (BrowserWindow.getAllWindows().length === 0) {
      const win = new BrowserWindow({ width: 1200, height: 850, title: 'Muse Team Hub' });
      attachWindowOpenHandler(win);
      win.loadFile(path.join(__dirname, 'web', 'index.html'));
    }
  });
});
app.on('window-all-closed', () => { if (process.platform !== 'darwin') app.quit(); });
module.exports = { openAccount };
