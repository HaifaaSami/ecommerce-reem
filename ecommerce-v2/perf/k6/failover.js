// المتطلب الخامس: ضغط متواصل 75 ثانية بينما يُوقَف app2 ثم يُعاد (السكربت scale/failover-test.sh يتحكم بالتوقيت).
// المراحل التقريبية: A = 0-15s (3 نسخ) | B = 15-35s (app2 متوقفة) | C = 35-75s (app2 تعود وتقلع)
import http from 'k6/http';
import exec from 'k6/execution';
import { sleep } from 'k6';
import { Counter } from 'k6/metrics';

const BASE = __ENV.BASE_URL || 'http://localhost:8080';
const J = { headers: { 'Content-Type': 'application/json' } };
const PHASES = ['A', 'B', 'C'];
const INSTANCES = ['app1', 'app2', 'app3'];
const c = {};
for (const p of PHASES) {
  for (const i of INSTANCES) c[`${i}_${p}`] = new Counter(`n_${i}_${p}`);
  c[`err_${p}`] = new Counter(`err_${p}`);
  c[`ord_${p}`] = new Counter(`ord_${p}`);
  c[`orderr_${p}`] = new Counter(`orderr_${p}`);
}

export const options = {
  setupTimeout: '60s',
  scenarios: {
    readers: { executor: 'constant-vus', vus: 25, duration: '75s', exec: 'read' },
    writers: { executor: 'constant-arrival-rate', rate: 2, timeUnit: '1s', duration: '75s',
      preAllocatedVUs: 5, exec: 'write' },
  },
};

export function setup() {
  const admin = http.post(`${BASE}/api/v1/auth/login`, JSON.stringify({ username: 'admin', password: 'Admin@12345' }), J).json('accessToken');
  const auth = { headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${admin}` } };
  const pid = http.post(`${BASE}/api/v1/products`, JSON.stringify({ name: 'Failover item', price: 1, category: 'failover' }), auth).json('id');
  http.put(`${BASE}/api/v1/products/${pid}/stock`, JSON.stringify({ quantity: 1000000 }), auth);
  const u = `fo${Date.now()}`;
  http.post(`${BASE}/api/v1/auth/register`, JSON.stringify({ username: u, password: 'password123' }), J);
  const token = http.post(`${BASE}/api/v1/auth/login`, JSON.stringify({ username: u, password: 'password123' }), J).json('accessToken');
  return { pid, token };
}

function phase() {
  const t = (Date.now() - exec.scenario.startTime) / 1000;
  return t < 15 ? 'A' : t < 35 ? 'B' : 'C';
}

function record(res, p, isOrder) {
  const inst = res.headers['X-Instance'];
  if (c[`${inst}_${p}`]) c[`${inst}_${p}`].add(1);
  const bad = res.status === 0 || res.status >= 500;
  if (isOrder) { c[`ord_${p}`].add(1); if (bad || res.status !== 201) c[`orderr_${p}`].add(1); }
  else if (bad) c[`err_${p}`].add(1);
}

export function read() {
  const p = phase();
  const res = Math.random() < 0.5
    ? http.get(`${BASE}/api/v1/products?page=${Math.floor(Math.random() * 5)}&size=20`)
    : http.get(`${BASE}/api/v1/instance`);
  record(res, p, false);
  sleep(0.1);
}

export function write(d) {
  const p = phase();
  const res = http.post(`${BASE}/api/v1/orders`, JSON.stringify({ items: [{ productId: d.pid, quantity: 1 }] }),
    { headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${d.token}` } });
  record(res, p, true);
}

const v = (m) => (m && m.values ? m.values.count || 0 : 0);

export function handleSummary(data) {
  const m = data.metrics;
  const names = { A: 'A: 3 نسخ تعمل', B: 'B: app2 متوقفة', C: 'C: app2 تعود' };
  let out = '\n# الاستمرارية أثناء إيقاف نسخة\n\n| المرحلة | app1 | app2 | app3 | أخطاء قراءة | طلبات شراء | شراء فاشل |\n|---|---:|---:|---:|---:|---:|---:|\n';
  let errs = 0, oerr = 0;
  for (const p of PHASES) {
    errs += v(m[`err_${p}`]); oerr += v(m[`orderr_${p}`]);
    out += `| ${names[p]} | ${v(m[`n_app1_${p}`])} | ${v(m[`n_app2_${p}`])} | ${v(m[`n_app3_${p}`])} | ${v(m[`err_${p}`])} | ${v(m[`ord_${p}`])} | ${v(m[`orderr_${p}`])} |\n`;
  }
  out += `\nالمجموع: ${v(m.http_reqs)} طلب | أخطاء قراءة: ${errs} | طلبات شراء فاشلة: ${oerr}\n`;
  out += errs + oerr === 0 ? 'PASS: لم يفشل أي طلب رغم توقف نسخة.\n' : 'تحقق: هناك طلبات فشلت أثناء الإيقاف.\n';
  return { stdout: out + '\n', '/perf/results/scale-failover.md': out };
}
