'use strict';
// The web app in a window of its own, served from this computer. The engine (Chromium) has Web Bluetooth and Web Serial;
// what a browser would ask the person is asked here, and closing the window keeps the radio connected.
const { app, BrowserWindow, Menu, Tray, ipcMain, nativeImage, nativeTheme, session, shell } = require('electron');
const fs = require('node:fs');
const path = require('node:path');
const site = require('./site');
const updater = require('./updater');
const lang = require('./lang');
const { t } = lang;

const SITE = 'https://megathelegend.github.io/Open-UV5R-Mini/';
const PORT = 47825;            // always the same: the page's settings belong to the address
const ORIGIN = `http://127.0.0.1:${PORT}`;
const START = `${ORIGIN}/remote.html?app=1#remote`;

// Web Bluetooth is behind this on Linux. Do not turn on Chromium's "new permissions backend" (nor, on Windows, the
// experimental features that bring it): Electron does not have it, and connecting then takes the app down
if (process.platform === 'linux') app.commandLine.appendSwitch('enable-features', 'WebBluetooth');
// the link and LISTEN go on while the window is hidden or covered
app.commandLine.appendSwitch('disable-renderer-backgrounding');
app.commandLine.appendSwitch('disable-background-timer-throttling');
app.commandLine.appendSwitch('autoplay-policy', 'no-user-gesture-required');

let win = null, tray = null, quitting = false;

const bundled = app.isPackaged ? path.join(process.resourcesPath, 'site') : path.join(__dirname, '..', 'site');
// the colour behind a window before its page is drawn; the pages themselves follow the system by themselves
const paper = () => (nativeTheme.shouldUseDarkColors ? '#131715' : '#eef0ed');
const ours = url => { try { return new URL(url).origin === ORIGIN; } catch { return false; } };

function show() {
  if (!win) return;
  win.show();
  win.focus();
}

// ---- the list a browser shows for requestDevice() and requestPort() ----
let pick = null, cancelled = 0;

function choose(title, rows, done) {
  if (pick) { pick.rows = rows; pick.done = done; pick.send(); return; }
  if (Date.now() - cancelled < 1000) { done(''); return; }   // the page asks again when the first list is cancelled
  const box = new BrowserWindow({
    parent: win, modal: true, width: 420, height: 460, title, autoHideMenuBar: true, minimizable: false,
    backgroundColor: paper(),
    webPreferences: { preload: path.join(__dirname, 'chooser-preload.js') },
  });
  pick = { box, rows, done, send: () => box.webContents.send('rows', title, pick.rows) };
  box.webContents.on('did-finish-load', () => pick && pick.send());
  box.on('closed', () => {
    const p = pick;
    pick = null;
    if (p) { cancelled = Date.now(); p.done(''); }
  });
  box.loadFile(path.join(__dirname, 'chooser.html'),
    { query: { looking: t('Looking...'), cancel: t('Cancel'), noname: t('(no name)') } });
}

ipcMain.on('picked', (e, id) => {
  const p = pick;
  if (!p || e.sender !== p.box.webContents) return;
  pick = null;
  if (!id) cancelled = Date.now();
  p.done(String(id || ''));
  p.box.close();
});

function allowOurPage() {
  const ses = session.defaultSession;
  ses.setPermissionCheckHandler((wc, permission, origin) => ours(origin));
  ses.setPermissionRequestHandler((wc, permission, done, details) => done(ours(details.requestingUrl)));
  ses.setDevicePermissionHandler(details => ours(details.origin));
  ses.setBluetoothPairingHandler((details, done) => done({ confirmed: true }));
  ses.on('select-serial-port', (e, ports, wc, done) => {
    e.preventDefault();
    choose(t('Choose the cable'), ports.map(p => ({ id: p.portId, name: p.displayName || p.portName, more: p.portName })), done);
  });
}

function open() {
  win = new BrowserWindow({
    width: 1100, height: 800, backgroundColor: paper(), autoHideMenuBar: true, title: 'UV-5R Mini',
    webPreferences: { backgroundThrottling: false },
  });
  const wc = win.webContents;
  wc.on('select-bluetooth-device', (e, devices, done) => {
    e.preventDefault();
    choose(t('Looking for radios'), devices.map(d => ({ id: d.deviceId, name: d.deviceName || t('(no name)'), more: d.deviceId })), done);
  });
  const outside = url => { if (/^https:/.test(url)) shell.openExternal(url); };
  wc.setWindowOpenHandler(({ url }) => {
    if (ours(url) || url.startsWith('blob:')) return { action: 'allow' };
    outside(url);
    return { action: 'deny' };
  });
  wc.on('will-navigate', (e, url) => {
    if (!ours(url)) { e.preventDefault(); outside(url); }
  });
  win.on('close', e => {
    if (quitting || !tray) return;
    e.preventDefault();          // the radio stays connected; Quit is in the tray
    win.hide();
  });
  // the page's language, for the menu and the dialogs; a page without languages leaves the computer's
  wc.on('did-finish-load', () => wc.executeJavaScript("document.querySelector('.lang-pick') && document.documentElement.lang")
    .then(code => { if (code) { lang.set(code); fillTray(); } }).catch(() => {}));
  win.loadURL(START);
}

let trayCheck = null;

function fillTray() {
  if (!tray) return;
  tray.setContextMenu(Menu.buildFromTemplate([
    { label: t('Open'), click: show },
    ...(trayCheck ? [{ label: t('Check for updates'), click: trayCheck }] : []),
    { label: t('Quit'), click: () => app.quit() },
  ]));
}

function makeTray(dir, checkNow) {
  try {
    const icon = nativeImage.createFromPath(path.join(dir, 'img', 'app-192.png')).resize({ width: 22, height: 22 });
    tray = new Tray(icon);
    tray.setToolTip('UV-5R Mini');
    trayCheck = checkNow;
    fillTray();
    tray.on('click', show);
  } catch (e) {
    console.error('no tray:', e.message);   // then closing the window quits
  }
}

if (!app.requestSingleInstanceLock()) app.quit();
else {
  app.on('second-instance', show);
  app.on('activate', show);        // macOS: the icon in the Dock
  app.on('before-quit', () => { quitting = true; });
  app.on('window-all-closed', () => app.quit());
  app.whenReady().then(async () => {
    lang.load(app);
    const data = path.join(app.getPath('userData'), 'web');
    fs.mkdirSync(data, { recursive: true });
    const dir = site.newest(bundled, data);
    try {
      await site.serve(dir, PORT);
    } catch (e) {
      require('electron').dialog.showErrorBox('UV-5R Mini', t('Cannot start: {0}', e.message));
      return app.quit();
    }
    allowOurPage();
    open();
    makeTray(dir, updater.start(() => { quitting = true; }));
    site.update(SITE, dir, data)
      .then(got => got && console.log('a newer site was downloaded: used from the next start'))
      .catch(e => console.log('no site update:', e.message));
  });
}
