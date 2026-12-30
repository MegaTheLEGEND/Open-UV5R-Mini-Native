// Puts the web site into native/site, the copy that ships inside the apps.
//   node native/fetch-site.mjs                 the published site
//   node native/fetch-site.mjs <folder>        a site already made (web/tools/mksite.py, or an unpacked Pages artifact)
import fs from 'node:fs';
import path from 'node:path';
import { createRequire } from 'node:module';
import { fileURLToPath } from 'node:url';

const site = createRequire(import.meta.url)('./desktop/site.js');
const here = path.dirname(fileURLToPath(import.meta.url));
const out = path.join(here, 'site');
const from = process.argv[2];

fs.rmSync(out, { recursive: true, force: true });
fs.mkdirSync(out, { recursive: true });

if (from) {
  fs.cpSync(from, out, { recursive: true });
  if (!fs.existsSync(path.join(out, site.LIST))) {   // a site made before mksite.py wrote the list
    const files = {};
    for (const e of fs.readdirSync(out, { recursive: true, withFileTypes: true })) {
      if (!e.isFile()) continue;
      const full = path.join(e.parentPath, e.name);
      files[path.relative(out, full).split(path.sep).join('/')] = site.sha(fs.readFileSync(full));
    }
    const built = fs.statSync(path.join(out, 'meta.json')).mtime.toISOString().slice(0, 19) + 'Z';
    fs.writeFileSync(path.join(out, site.LIST), JSON.stringify({ built, files }));
  }
} else {
  const data = fs.mkdtempSync(path.join(here, '.fetch-'));
  try {
    await site.update('https://megathelegend.github.io/Open-UV5R-Mini/', out, data);
    fs.rmSync(out, { recursive: true });
    fs.renameSync(path.join(data, fs.readFileSync(path.join(data, 'current'), 'utf8')), out);
  } finally {
    fs.rmSync(data, { recursive: true, force: true });
  }
}
console.log(`native/site: ${Object.keys(JSON.parse(fs.readFileSync(path.join(out, site.LIST))).files).length} files`);
