// The part of Web Bluetooth that web/lib/remote.js uses, answered by the app. WebKit has none of its own.
// Adapted from Open-UV5R-Mini-Native, android/app/src/main/assets/ble/page.js.
(() => {
  if (navigator.bluetooth) return;
  const devices = new Map(), values = new Map();
  // the reply comes back as the promise; an error as "name|message"
  const call = async (op, args = {}) => {
    try {
      return await window.webkit.messageHandlers.uv5r.postMessage({ ...args, op });
    } catch (e) {
      const [name, ...rest] = String(e.message || e).split('|');
      throw new DOMException(rest.join('|') || name, rest.length ? name : 'NetworkError');
    }
  };
  // sound from the radio with the mute switch on
  if (navigator.audioSession) navigator.audioSession.type = 'playback';
  const toBase64 = b => btoa(String.fromCharCode(...new Uint8Array(b.buffer || b, b.byteOffset || 0, b.byteLength)));
  const fromBase64 = s => new DataView(Uint8Array.from(atob(s), c => c.charCodeAt(0)).buffer);
  const key = (device, service, chr) => `${device}|${service}|${chr}`;

  class Characteristic extends EventTarget {
    constructor(device, service, uuid) { super(); this.where = { device, service, chr: uuid }; this.uuid = uuid; this.value = null; }
    async startNotifications() {
      values.set(key(this.where.device, this.where.service, this.uuid), this);   // the newest one hears the radio
      await call('notify', this.where);
      return this;
    }
    writeValueWithoutResponse(b) { return call('write', { ...this.where, data: toBase64(b), response: false }); }
    writeValueWithResponse(b) { return call('write', { ...this.where, data: toBase64(b), response: true }); }
    writeValue(b) { return this.writeValueWithResponse(b); }
  }

  class Device extends EventTarget {
    constructor(id, name) {
      super();
      this.id = id;
      this.name = name;
      const self = this;
      this.gatt = {
        connected: false,
        device: self,
        async connect() { await call('connect', { device: id }); this.connected = true; return this; },
        disconnect() { if (this.connected) self.gone(); call('disconnect', { device: id }).catch(() => {}); },
        async getPrimaryService(service) {
          await call('find', { device: id, service });
          return {
            uuid: service,
            async getCharacteristic(chr) {
              await call('find', { device: id, service, chr });
              return new Characteristic(id, service, chr);
            },
          };
        },
      };
    }
    gone() {
      this.gatt.connected = false;
      queueMicrotask(() => this.dispatchEvent(new Event('gattserverdisconnected')));
    }
  }

  const device = d => {
    if (!devices.has(d.device)) devices.set(d.device, new Device(d.device, d.name));
    return devices.get(d.device);
  };

  window.__uv5r = m => {
    if (m.event === 'value') {
      const c = values.get(key(m.device, m.service, m.chr));
      if (c) { c.value = fromBase64(m.data); c.dispatchEvent(new Event('characteristicvaluechanged')); }
    } else if (m.event === 'gone') {
      const d = devices.get(m.device);
      if (d && d.gatt.connected) d.gone();
    }
  };

  // WKWebView's own screen wake lock is not to be relied on: the app keeps the screen on instead. The pages
  // ask for one during every transfer to the radio (lib/awake.js).
  const locks = new Set();
  const tell = () => call('awake', { on: locks.size > 0 }).catch(() => {});
  Object.defineProperty(navigator, 'wakeLock', {
    value: {
      async request() {
        const lock = new EventTarget();
        lock.released = false;
        lock.release = async () => {
          if (!locks.delete(lock)) return;
          lock.released = true;
          tell();
          lock.dispatchEvent(new Event('release'));
        };
        locks.add(lock);
        tell();
        return lock;
      },
    },
  });

  Object.defineProperty(navigator, 'bluetooth', {
    value: {
      getAvailability: async () => true,
      getDevices: async () => (await call('devices')).map(device),
      requestDevice: async (options = {}) => {
        const services = (options.filters || []).flatMap(f => f.services || []);
        return device(await call('request', { services }));
      },
    },
  });
})();
