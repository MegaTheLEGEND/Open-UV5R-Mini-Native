// Carries messages between page.js (in the page) and the app. The app checks which page is asking.
const port = browser.runtime.connectNative('uv5r');
window.addEventListener('message', e => {
  if (e.source === window && e.data && e.data.uv5r === 'to-app') port.postMessage(e.data.msg);
});
// the page's language, for the app's own words. Only from a page that has languages (web/lib/i18n.js).
window.addEventListener('load', () => {
  if (document.querySelector('.lang-pick'))
    port.postMessage({ id: 0, op: 'lang', lang: document.documentElement.lang });
});
port.onMessage.addListener(msg => window.postMessage({ uv5r: 'from-app', msg }, location.origin));
