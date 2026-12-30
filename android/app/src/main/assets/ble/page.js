// The part of Web Bluetooth that web/lib/remote.js uses, answered by the app. GeckoView has none of its own.
(() => {
  if (navigator.bluetooth) return;
  const calls = new Map(), devices = new Map(), values = new Map();
  let next = 1;
  const call = (op, args = {}) => new Promise((res, rej) => {
    const id = next++;
    calls.set(id, { res, rej });
    window.postMessage({ uv5r: 'to-app', msg: { ...args, id, op } }, location.origin);
  });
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

  window.addEventListener('message', e => {
    if (e.source !== window || !e.data || e.data.uv5r !== 'from-app') return;
    const m = e.data.msg;
    if (m.event === 'value') {
      const c = values.get(key(m.device, m.service, m.chr));
      if (c) { c.value = fromBase64(m.data); c.dispatchEvent(new Event('characteristicvaluechanged')); }
    } else if (m.event === 'stoplisten') {               // the notification's button
      if (heard) document.getElementById('b-listen')?.click();
    } else if (m.event === 'gone') {
      const d = devices.get(m.device);
      if (d && d.gatt.connected) d.gone();
    } else {
      const c = calls.get(m.id);
      if (!c) return;
      calls.delete(m.id);
      if (m.error) c.rej(new DOMException(m.error, m.name || 'NetworkError'));
      else c.res(m.result);
    }
  });

  // The engine takes a screen wake lock and does nothing with it here: the app keeps the screen on instead. The pages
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

  // The notification says when the radio is being listened to. The page's Listen button in the top bar reads "Listening"
  // then (web/remote.js).
  let heard = false;
  setInterval(() => {
    const on = document.getElementById('b-sound')?.textContent === 'Listening';
    if (on === heard) return;
    heard = on;
    call('listening', { on }).catch(() => {});
  }, 500);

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
