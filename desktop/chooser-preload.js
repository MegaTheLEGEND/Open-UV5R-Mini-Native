'use strict';
const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('chooser', {
  rows: show => ipcRenderer.on('rows', (e, title, rows) => show(title, rows)),
  pick: id => ipcRenderer.send('picked', id),
});
