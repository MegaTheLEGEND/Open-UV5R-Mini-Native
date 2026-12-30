// One short hash of the web interface (the pages, not the firmware sources, compiler and apps the site also carries),
// so the build workflow makes a new release only when the interface changed. The apps fetch the rest by themselves.
import fs from 'node:fs';
import crypto from 'node:crypto';

const files = JSON.parse(fs.readFileSync(new URL('./site/files.json', import.meta.url), 'utf8')).files;
const data = /^(versions|toolchain|sdk|market|apps|wiki|fonts)\/|^meta\.json$/;
const list = Object.keys(files).filter(n => !data.test(n)).sort().map(n => `${n} ${files[n]}`).join('\n');
console.log(crypto.createHash('sha256').update(list).digest('hex').slice(0, 16));
