// Kerangka orisinal Muse Team (Windows, Electron).
// Tiap akun = session partition persisten terpisah (cookie/storage terisolasi),
// semua panel aktif bersamaan, tanpa batas 15 akun.
// Login manual oleh pengguna; tidak ada otomasi login/kirim/persetujuan.
// VPN: tunnel WireGuard per aplikasi dari .conf impor pengguna (native helper),
// atau proxy per akun via session.setProxy. VPN tidak mengubah kuota akun.
const { app, BrowserWindow, session } = require('electron');
const path = require('path');

function openAccount(account) {
  const ses = session.fromPartition(`persist:akun-${account.id}`);
  if (account.proxy) ses.setProxy({ proxyRules: account.proxy });
  const win = new BrowserWindow({ width: 1100, height: 800, title: `Muse Team — ${account.name}`,
    webPreferences: { session: ses } });
  win.loadURL('https://muse.ai');
  return win;
}

app.whenReady().then(() => {
  // Menu tim (Akun, Papan Tugas, Skill, Obrolan, Broadcast, Preset, Jadwal,
  // Analitik, VPN, Pengaturan) dimuat dari web/index.html (terpaket di dalam aplikasi) sebagai jendela utama;
  // panel akun dibuka lewat openAccount() per akun terdaftar.
  const main = new BrowserWindow({ width: 1200, height: 850, title: 'Muse Team' });
  main.loadFile(path.join(__dirname, 'web', 'index.html'));
});
module.exports = { openAccount };
