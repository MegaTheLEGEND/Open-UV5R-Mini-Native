// Carries messages between page.js (in the page) and the app. The app checks which page is asking.
const port = browser.runtime.connectNative('uv5r');
window.addEventListener('message', e => {
  if (e.source === window && e.data && e.data.uv5r === 'to-app') port.postMessage(e.data.msg);
});
port.onMessage.addListener(msg => window.postMessage({ uv5r: 'from-app', msg }, location.origin));
