/*
 * عميل STOMP صغير فوق WebSocket (بدون مكتبات خارجية) + أدوات مشتركة للصفحتين.
 * STOMP بروتوكول نصي بسيط: كل إطار = أمر + ترويسات + سطر فارغ + جسم + \0
 */
class MiniStomp {
  constructor(token) {
    this.token = token;
    this.subs = new Map();
    this.counter = 0;
    this.onError = null;   // (message) => {}  خطأ بعد الاتصال (مثلاً رفض اشتراك)
    this.onClose = null;   // (event) => {}
  }

  connect() {
    return new Promise((resolve, reject) => {
      const scheme = location.protocol === 'https:' ? 'wss' : 'ws';
      this.ws = new WebSocket(`${scheme}://${location.host}/ws`, ['v12.stomp']);
      let connected = false;
      this.ws.onopen = () => this.frame('CONNECT', {
        'accept-version': '1.2', host: location.hostname, 'heart-beat': '0,0',
        Authorization: 'Bearer ' + this.token,            // الهوية تُفحص في الخادم (StompAuthInterceptor)
      });
      this.ws.onmessage = (ev) => {
        for (const f of MiniStomp.parse(ev.data)) {
          if (f.command === 'CONNECTED') { connected = true; resolve(this); }
          else if (f.command === 'MESSAGE') {
            const cb = this.subs.get(f.headers.subscription);
            if (cb) cb(JSON.parse(f.body), f.headers);
          } else if (f.command === 'ERROR') {
            const msg = f.headers.message || f.body || 'STOMP error';
            if (!connected) reject(new Error(msg)); else if (this.onError) this.onError(msg);
          }
        }
      };
      this.ws.onclose = (e) => {
        if (!connected) reject(new Error('connection closed (' + e.code + ')'));
        if (this.onClose) this.onClose(e);
      };
    });
  }

  subscribe(destination, callback) {
    const id = 'sub-' + (++this.counter);
    this.subs.set(id, callback);
    this.frame('SUBSCRIBE', { id, destination });
    return id;
  }

  unsubscribe(id) {
    if (!id || !this.subs.has(id)) return;
    this.subs.delete(id);
    try { this.frame('UNSUBSCRIBE', { id }); } catch (e) { /* closed */ }
  }

  close() {
    try { this.frame('DISCONNECT', {}); } catch (e) { /* already closed */ }
    try { this.ws.close(); } catch (e) { /* ignore */ }
  }

  frame(command, headers, body = '') {
    let f = command + '\n';
    for (const [k, v] of Object.entries(headers)) f += k + ':' + v + '\n';
    this.ws.send(f + '\n' + body + '\0');
  }

  static parse(data) {
    const out = [];
    for (const raw of String(data).split('\0')) {
      const text = raw.replace(/^[\r\n]+/, '');
      if (!text) continue;
      const sep = text.indexOf('\n\n');
      const head = (sep < 0 ? text : text.slice(0, sep)).split('\n');
      const headers = {};
      for (const line of head.slice(1)) {
        const i = line.indexOf(':');
        if (i > 0 && !(line.slice(0, i) in headers)) {
          headers[line.slice(0, i)] = line.slice(i + 1)
            .replace(/\\c/g, ':').replace(/\\n/g, '\n').replace(/\\r/g, '\r').replace(/\\\\/g, '\\');
        }
      }
      out.push({ command: head[0].trim(), headers, body: sep < 0 ? '' : text.slice(sep + 2) });
    }
    return out;
  }
}

/* ---------------- أدوات مشتركة ---------------- */
const api = {
  token: null,
  async call(method, path, body) {
    const res = await fetch('/api/v1' + path, {
      method,
      headers: Object.assign({ 'Content-Type': 'application/json' },
        this.token ? { Authorization: 'Bearer ' + this.token } : {}),
      body: body === undefined ? undefined : JSON.stringify(body),
    });
    const text = await res.text();
    const data = text ? JSON.parse(text) : null;
    if (!res.ok) throw new Error((data && (data.message || data.error)) || ('HTTP ' + res.status));
    return data;
  },
  async login(username, password) {
    const r = await this.call('POST', '/auth/login', { username, password });
    this.token = r.accessToken;
    return jwtPayload(this.token);
  },
};

function jwtPayload(token) {
  const b64 = token.split('.')[1].replace(/-/g, '+').replace(/_/g, '/');
  return JSON.parse(decodeURIComponent(escape(atob(b64))));
}

const STATUS_AR = {
  PENDING: 'قيد المراجعة', CONFIRMED: 'تمت الموافقة', SHIPPED: 'تم الشحن',
  DELIVERED: 'تم التسليم', CANCELLED: 'ملغى',
};

function el(tag, attrs = {}, ...children) {
  const e = document.createElement(tag);
  for (const [k, v] of Object.entries(attrs)) {
    if (k === 'class') e.className = v;
    else if (k.startsWith('on')) e.addEventListener(k.slice(2), v);
    else e.setAttribute(k, v);
  }
  for (const c of children) e.append(c instanceof Node ? c : document.createTextNode(String(c)));
  return e;
}

function timeOf(iso) {
  return iso ? new Date(iso).toLocaleTimeString('en-GB') : '';
}

/** يجرّب الاشتراك باتصال منفصل: الرفض يصل كإطار ERROR خلال جزء من الثانية. */
async function probeSubscription(token, destination) {
  const s = new MiniStomp(token);
  try { await s.connect(); } catch (e) { return { allowed: false, reason: e.message }; }
  return new Promise((resolve) => {
    const done = (r) => { clearTimeout(t); s.onError = null; s.onClose = null; s.close(); resolve(r); };
    s.onError = (m) => done({ allowed: false, reason: m });
    s.onClose = () => done({ allowed: false, reason: 'connection closed by server' });
    const t = setTimeout(() => done({ allowed: true, reason: 'subscribed' }), 1500);
    s.subscribe(destination, () => {});
  });
}
