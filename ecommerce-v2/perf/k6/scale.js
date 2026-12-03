// المتطلب الخامس: توزيع N طلب (افتراضياً 500) على النسخ الثلاث عبر Nginx، 50 مستخدماً متزامناً.
//   docker compose run --rm k6 run -e N=500 /perf/k6/scale.js
import http from 'k6/http';
import { Counter, Trend } from 'k6/metrics';

const BASE = __ENV.BASE_URL || 'http://localhost:8080';
const N = parseInt(__ENV.N || '500', 10);
const INSTANCES = ['app1', 'app2', 'app3'];
const count = {}, lat = {};
for (const i of INSTANCES) { count[i] = new Counter(`inst_${i}`); lat[i] = new Trend(`lat_${i}`, true); }
const other = new Counter('inst_other');
const failed = new Counter('failed');

export const options = {
  scenarios: { burst: { executor: 'shared-iterations', vus: 50, iterations: N, maxDuration: '3m' } },
  summaryTrendStats: ['med', 'p(95)', 'max'],
};

export function setup() {
  const r = http.post(`${BASE}/api/v1/auth/login`, JSON.stringify({ username: 'perf_user_1', password: 'password123' }),
    { headers: { 'Content-Type': 'application/json' } });
  return { token: r.status === 200 ? r.json('accessToken') : null };
}

export default function (d) {
  const r = Math.random();
  let res;
  if (r < 0.35) res = http.get(`${BASE}/api/v1/products?page=${Math.floor(Math.random() * 5)}&size=20`);
  else if (r < 0.6) res = http.get(`${BASE}/api/v1/instance`);
  else if (r < 0.85 || !d.token) res = http.get(`${BASE}/api/v1/products?category=category-0${1 + Math.floor(Math.random() * 9)}`);
  else res = http.get(`${BASE}/api/v1/orders/my?size=10`, { headers: { Authorization: `Bearer ${d.token}` } });

  const inst = res.headers['X-Instance'];
  if (count[inst]) { count[inst].add(1); lat[inst].add(res.timings.duration); } else other.add(1);
  if (res.status === 0 || res.status >= 500) failed.add(1);
}

const v = (m, k) => (m && m.values && m.values[k] !== undefined ? m.values[k] : 0);

export function handleSummary(data) {
  const m = data.metrics;
  const total = INSTANCES.reduce((s, i) => s + v(m[`inst_${i}`], 'count'), 0) + v(m.inst_other, 'count');
  let out = `\n# توزيع ${N} طلب على النسخ (50 مستخدماً متزامناً)\n\n| النسخة | الطلبات | النسبة | p50 ms | p95 ms |\n|---|---:|---:|---:|---:|\n`;
  for (const i of INSTANCES) {
    const c = v(m[`inst_${i}`], 'count');
    out += `| ${i} | ${c} | ${total ? ((c / total) * 100).toFixed(1) : 0}% | ${v(m[`lat_${i}`], 'med').toFixed(1)} | ${v(m[`lat_${i}`], 'p(95)').toFixed(1)} |\n`;
  }
  if (v(m.inst_other, 'count')) out += `| (بدون X-Instance) | ${v(m.inst_other, 'count')} | | | |\n`;
  out += `\nالمجموع: ${total} | أخطاء (5xx/اتصال): ${v(m.failed, 'count')} | طلبات/ثانية: ${v(m.http_reqs, 'rate').toFixed(1)}\n`;
  return { stdout: out + '\n', '/perf/results/scale-distribution.md': out };
}
