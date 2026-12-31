'use strict';
// The app's own words (native/lang/strings.json), in the page's language; the computer's until a page has said.
const fs = require('node:fs');
const path = require('node:path');

let all = {}, words = {};

function load(app) {
  const file = app.isPackaged ? path.join(process.resourcesPath, 'strings.json') : path.join(__dirname, '..', 'lang', 'strings.json');
  try { all = JSON.parse(fs.readFileSync(file, 'utf8')); } catch (e) { console.log('no translations:', e.message); }
  set(app.getLocale());
}
function set(language) { words = all[String(language).split('-')[0]] || {}; }
const t = (english, ...values) => (words[english] || english).replace(/\{(\d+)\}/g, (m, i) => (i < values.length ? String(values[i]) : m));

module.exports = { load, set, t };
