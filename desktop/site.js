'use strict';
// The web pages inside the app: a copy that ships with it, newer copies taken from the published site, and a server for
// whichever is newest. No page is written here. native/android/.../Site.java does the same on Android.
const http = require('node:http');
const fs = require('node:fs');
const fsp = require('node:fs/promises');
const path = require('node:path');
const crypto = require('node:crypto');

const LIST = 'files.json';   // {built, files: {path: sha256}}, written by web/tools/mksite.py
const TYPES = {
  '.html': 'text/html; charset=utf-8', '.js': 'text/javascript; charset=utf-8', '.mjs': 'text/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8', '.json': 'application/json; charset=utf-8', '.wasm': 'application/wasm',
  '.png': 'image/png', '.jpg': 'image/jpeg', '.svg': 'image/svg+xml', '.ico': 'image/x-icon',
  '.webmanifest': 'application/manifest+json', '.txt': 'text/plain; charset=utf-8', '.md': 'text/plain; charset=utf-8',
};

const sha = data => crypto.createHash('sha256').update(data).digest('hex');

// a name from a list or a request that stays inside the folder
function safe(name) {
  return typeof name === 'string' && name.length > 0 && !/[\\:\0]/.test(name)
    && name.split('/').every(p => p !== '' && p !== '.' && p !== '..');
}

function listOf(dir) {
  try {
    const l = JSON.parse(fs.readFileSync(path.join(dir, LIST), 'utf8'));
    return l && typeof l.built === 'string' && l.files ? l : null;
  } catch { return null; }
}

/** The folder to serve: the newer of the app's own copy and the last one downloaded. */
function newest(bundled, data) {
  let dir = bundled;
  try {
    const got = path.join(data, fs.readFileSync(path.join(data, 'current'), 'utf8').trim());
    const a = listOf(got), b = listOf(bundled);
    if (a && (!b || a.built > b.built)) dir = got;
  } catch { /* nothing downloaded yet */ }
  return dir;
}

/** Takes the published site if it is newer than the folder in use. It is used from the next start. */
async function update(site, using, data, fetcher = fetch) {
  const get = async name => {
    const r = await fetcher(new URL(name.split('/').map(encodeURIComponent).join('/'), site), { cache: 'no-store' });
    if (!r.ok) throw new Error(`${name}: ${r.status}`);
    return Buffer.from(await r.arrayBuffer());
  };
  const raw = await get(LIST);
  const list = JSON.parse(raw.toString('utf8'));
  const have = listOf(using);
  if (have && list.built <= have.built) return false;
  const names = Object.keys(list.files);
  if (!names.length || !names.every(safe)) throw new Error('the list of files is not usable');

  const id = 'site-' + sha(raw).slice(0, 12);
  const dir = path.join(data, id);
  await fsp.rm(dir, { recursive: true, force: true });
  for (const name of names) {
    const want = list.files[name];
    let body = await fsp.readFile(path.join(using, name)).catch(() => null);
    if (!body || sha(body) !== want) body = await get(name);
    if (sha(body) !== want) throw new Error(`${name}: not what the list says (the site is being published?)`);
    await fsp.mkdir(path.dirname(path.join(dir, name)), { recursive: true });
    await fsp.writeFile(path.join(dir, name), body);
  }
  await fsp.writeFile(path.join(dir, LIST), raw);
  await fsp.writeFile(path.join(data, 'current.new'), id);
  await fsp.rename(path.join(data, 'current.new'), path.join(data, 'current'));
  for (const old of await fsp.readdir(data))   // the one being served stays until the next start
    if (old.startsWith('site-') && old !== id && path.join(data, old) !== using)
      await fsp.rm(path.join(data, old), { recursive: true, force: true });
  return true;
}

/** Serves a folder to this computer only. */
function serve(dir, port) {
  const server = http.createServer(async (req, res) => {
    const end = code => { res.writeHead(code); res.end(); };
    // only our own address: another site's name pointed at 127.0.0.1 gets nothing
    if (req.headers.host !== `127.0.0.1:${server.address().port}`) return end(403);
    if (req.method !== 'GET' && req.method !== 'HEAD') return end(405);
    let name;
    try { name = decodeURIComponent(new URL(req.url, 'http://x').pathname).slice(1); } catch { return end(400); }
    if (name === '' || name.endsWith('/')) name += 'index.html';
    if (!safe(name)) return end(404);
    let file = path.join(dir, name);
    try {
      if ((await fsp.stat(file)).isDirectory()) {
        res.writeHead(301, { Location: `/${name}/` });
        return res.end();
      }
      const body = await fsp.readFile(file);
      res.writeHead(200, {
        'Content-Type': TYPES[path.extname(file).toLowerCase()] || 'application/octet-stream',
        'Content-Length': body.length, 'Cache-Control': 'no-cache',
      });
      res.end(req.method === 'HEAD' ? undefined : body);
    } catch { end(404); }
  });
  return new Promise((res, rej) => {
    server.once('error', rej);
    server.listen(port, '127.0.0.1', () => res(server));
  });
}

module.exports = { LIST, sha, safe, newest, update, serve };
