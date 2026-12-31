'use strict';
// A newer app from this repository's releases: fetched in the background, installed when the person says so (or at Quit).
// The Windows portable .exe cannot replace itself and is left alone, and so is macOS, which only lets an app signed
// with a paid Apple certificate replace itself.
const { app, dialog } = require('electron');
const { t } = require('./lang');

function start(beforeRestart) {
  if (!app.isPackaged || process.env.PORTABLE_EXECUTABLE_FILE || process.platform === 'darwin') return null;
  const { autoUpdater } = require('electron-updater');
  autoUpdater.autoDownload = true;
  autoUpdater.autoInstallOnAppQuit = true;
  let asked = null, byHand = false;
  autoUpdater.on('update-downloaded', async info => {
    if (asked === info.version && !byHand) return;
    asked = info.version;
    const r = await dialog.showMessageBox({
      type: 'info', buttons: [t('Restart now'), t('Later')], defaultId: 1, cancelId: 1,
      message: t('UV-5R Mini {0} is ready.', info.version),
      detail: t('Restarting drops the radio link for a moment. "Later" installs it when you quit.'),
    });
    if (r.response === 0) {
      beforeRestart();
      autoUpdater.quitAndInstall();
    }
  });
  autoUpdater.on('update-not-available', () => {
    if (byHand) dialog.showMessageBox({ message: t('This is the newest version.') });
    byHand = false;
  });
  autoUpdater.on('error', e => {
    console.log('no app update:', e.message);
    if (byHand) dialog.showMessageBox({ type: 'warning', message: t('Could not check for an update.'), detail: e.message });
    byHand = false;
  });
  const check = () => autoUpdater.checkForUpdates().catch(() => {});
  check();
  setInterval(check, 6 * 60 * 60 * 1000);
  return () => { byHand = true; check(); };
}

module.exports = { start };
