'use strict';
const test = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const http = require('node:http');
const site = require('../desktop/site');

function folder(files, built) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'uv5r-site-'));
  const list = {};
  for (const [name, body] of Object.entries(files)) {
    fs.mkdirSync(path.dirname(path.join(dir, name)), { recursive: true });
    fs.writeFileSync(path.join(dir, name), body);
    list[name] = site.sha(Buffer.from(body));
  }
  fs.writeFileSync(path.join(dir, site.LIST), JSON.stringify({ built, files: list }));
  return dir;
}

const from = dir => async url => {
  const name = decodeURIComponent(new URL(url).pathname.slice(1));
  return fs.existsSync(path.join(dir, name))
    ? new Response(fs.readFileSync(path.join(dir, name))) : new Response('', { status: 404 });
};

test('a newer site is downloaded and used; an older one is not', async () => {
  const bundled = folder({ 'index.html': 'old', 'lib/a.js': 'same' }, '2026-01-01');
  const published = folder({ 'index.html': 'new', 'lib/a.js': 'same' }, '2026-02-01');
  const data = fs.mkdtempSync(path.join(os.tmpdir(), 'uv5r-data-'));
  assert.equal(site.newest(bundled, data), bundled);
  assert.equal(await site.update('http://site/', bundled, data, from(published)), true);
  const now = site.newest(bundled, data);
  assert.equal(fs.readFileSync(path.join(now, 'index.html'), 'utf8'), 'new');
  assert.equal(await site.update('http://site/', now, data, from(bundled)), false);
});

test('a file that does not match the list changes nothing', async () => {
  const bundled = folder({ 'index.html': 'old' }, '2026-01-01');
  const published = folder({ 'index.html': 'new' }, '2026-02-01');
  fs.writeFileSync(path.join(published, 'index.html'), 'something else');
  const data = fs.mkdtempSync(path.join(os.tmpdir(), 'uv5r-data-'));
  await assert.rejects(site.update('http://site/', bundled, data, from(published)));
  assert.equal(site.newest(bundled, data), bundled);
});

test('names that leave the folder are refused', () => {
  for (const bad of ['../x', 'a/../../x', '/etc/passwd', 'c:/x', 'a\\b', '', 'a//b']) assert.equal(site.safe(bad), false, bad);
  assert.equal(site.safe('lib/a.js'), true);
});

test('the server answers its own address only, with the right types', async () => {
  const dir = folder({ 'index.html': 'hi', 'wiki/index.html': 'wiki', 'lib/a.js': 'x' }, '2026-01-01');
  const server = await site.serve(dir, 0);
  const { port } = server.address();
  const get = (url, host = `127.0.0.1:${port}`) => new Promise(res => {
    http.get({ host: '127.0.0.1', port, path: url, headers: { host } }, r => {
      let body = '';
      r.on('data', d => { body += d; });
      r.on('end', () => res({ status: r.statusCode, type: r.headers['content-type'], body }));
    });
  });
  assert.equal((await get('/')).body, 'hi');
  assert.equal((await get('/wiki/')).body, 'wiki');
  assert.equal((await get('/wiki')).status, 301);
  assert.match((await get('/lib/a.js')).type, /javascript/);
  assert.equal((await get('/', 'evil.example')).status, 403);
  assert.equal((await get('/%2e%2e%2f%2e%2e%2fwindows/win.ini')).status, 404);
  server.close();
});
