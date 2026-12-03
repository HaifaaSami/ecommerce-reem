// اختبار الضغط (المتطلب الثالث) بأداة k6.
//
// التشغيل من مجلد المشروع (k6 داخل Docker، لا حاجة لتثبيته):
//   docker compose run --rm k6 run -e LABEL=before /perf/k6/load.js
//   docker compose run --rm k6 run -e LABEL=after  /perf/k6/load.js
// خيارات: -e VUS=50 (عدد المستخدمين المتزامنين)  -e DURATION=60s (مدة الحمل الثابت)
//
// النتائج: perf/results/<LABEL>.json و <LABEL>.md، وفي تشغيل "after" أيضاً perf/results/comparison.md

import http from 'k6/http';
import { check, sleep } from 'k6';
import exec from 'k6/execution';
import { Counter, Rate, Trend } from 'k6/metrics';

const BASE = __ENV.BASE_URL || 'http://localhost:8080';
const LABEL = __ENV.LABEL || 'run';
const VUS = parseInt(__ENV.VUS || '50', 10);
const DURATION = __ENV.DURATION || '60s';
const RESULTS = __ENV.RESULTS_DIR || '/perf/results';

const ENDPOINTS = {
  products_list: 'GET /products?category=..&page=..',
  product_detail: 'GET /products/{id}',
  product_detail_304: 'GET /products/{id} + If-None-Match',
  my_orders: 'GET /orders/my?sort=createdAt,desc',
  admin_orders: 'GET /orders?size=50&sort=createdAt,desc',
};
const lat = {};
const count = {};
for (const k of Object.keys(ENDPOINTS)) {
  lat[k] = new Trend(`lat_${k}`, true);
  count[k] = new Counter(`n_${k}`);
}
const notModified = new Rate('etag_304_rate');
const cacheHit = new Rate('redis_hit_rate');

// نتائج "before" (إن وُجدت) للمقارنة في نهاية تشغيل "after"
let before = null;
if (LABEL !== 'before') {
  try { before = JSON.parse(open(`${RESULTS}/before.json`)); } catch (e) { before = null; }
}

export const options = {
  setupTimeout: '180s',
  scenarios: {
    shoppers: {
      executor: 'ramping-vus',
      startVUs: 0,
      stages: [
        { duration: '15s', target: VUS },   // تسخين
        { duration: DURATION, target: VUS }, // حمل ثابت
        { duration: '5s', target: 0 },
      ],
      gracefulRampDown: '5s',
    },
  },
  summaryTrendStats: ['avg', 'med', 'p(95)', 'p(99)', 'max'],
};

const JSON_HDR = { headers: { 'Content-Type': 'application/json' } };

function login(username, password) {
  const r = http.post(`${BASE}/api/v1/auth/login`, JSON.stringify({ username, password }), JSON_HDR);
  return r.status === 200 ? r.json('accessToken') : null;
}

export function setup() {
  const admin = login('admin', 'Admin@12345');
  if (!admin) exec.test.abort('admin login failed - is the app running on ' + BASE + '?');

  const customers = [];
  for (let i = 1; i <= Math.min(VUS, 50); i++) {
    const t = login(`perf_user_${i}`, 'password123');
    if (t) customers.push(t);
  }
  if (customers.length === 0) exec.test.abort('perf_user_* not found: run perf/seed.sql first');

  // أرقام منتجات حقيقية (الأرقام قد لا تكون متسلسلة): 50 منتجاً من كل تصنيف من الـ 40
  const ids = [];
  for (let c = 1; c <= 40; c++) {
    const r = http.get(`${BASE}/api/v1/products?category=category-${String(c).padStart(2, '0')}&size=50&sort=id`);
    if (r.status === 200) for (const p of r.json('content')) ids.push(p.id);
  }
  if (ids.length < 200) exec.test.abort('not enough seeded products: run perf/seed.sql first');
  return { admin, customers, ids };
}

// لكل مستخدم افتراضي (VU): آخر ETag رآه لكل منتج، كما يفعل المتصفح
const etags = {};

function randInt(a, b) { return a + Math.floor(Math.random() * (b - a + 1)); }

function record(name, res) {
  lat[name].add(res.timings.duration);
  count[name].add(1);
  const xc = res.headers['X-Cache'];
  if (xc) cacheHit.add(xc === 'HIT');
}

export default function (data) {
  const token = data.customers[(__VU - 1) % data.customers.length];
  const auth = { headers: { Authorization: `Bearer ${token}` } };
  const r = Math.random();

  if (r < 0.35) {
    // تصفح قائمة: 40 تصنيفاً × أول 5 صفحات
    const cat = 'category-' + String(randInt(1, 40)).padStart(2, '0');
    const res = http.get(`${BASE}/api/v1/products?category=${cat}&page=${randInt(0, 4)}&size=20`,
      { tags: { name: 'products_list' } });
    check(res, { 'list 200': (x) => x.status === 200 });
    record('products_list', res);
  } else if (r < 0.65) {
    // تفاصيل منتج: 80% من الزيارات على 200 منتج مشهور، والباقي على أي منتج
    const id = Math.random() < 0.8
      ? data.ids[randInt(0, 199)]
      : data.ids[randInt(0, data.ids.length - 1)];
    const params = { tags: { name: 'product_detail' }, headers: {} };
    const known = etags[id];
    if (known) params.headers['If-None-Match'] = known;
    const res = http.get(`${BASE}/api/v1/products/${id}`, params);
    check(res, { 'detail 200/304': (x) => x.status === 200 || x.status === 304 });
    if (res.headers.Etag || res.headers.ETag) etags[id] = res.headers.Etag || res.headers.ETag;
    if (known) {
      notModified.add(res.status === 304);
      record('product_detail_304', res);
    } else {
      record('product_detail', res);
    }
  } else if (r < 0.9) {
    const res = http.get(`${BASE}/api/v1/orders/my?page=0&size=10&sort=createdAt,desc`,
      Object.assign({ tags: { name: 'my_orders' } }, auth));
    check(res, { 'my orders 200': (x) => x.status === 200 });
    record('my_orders', res);
  } else {
    const res = http.get(`${BASE}/api/v1/orders?size=50&sort=createdAt,desc&page=${randInt(0, 9)}`,
      { tags: { name: 'admin_orders' }, headers: { Authorization: `Bearer ${data.admin}` } });
    check(res, { 'admin orders 200': (x) => x.status === 200 });
    record('admin_orders', res);
  }
  sleep(0.05);
}

// ---------------------------------------------------------------- التقرير
function val(m, stat) { return m && m.values && m.values[stat] !== undefined ? m.values[stat] : null; }
function ms(v) { return v === null ? '-' : v.toFixed(1); }
function pct(v) { return v === null ? '-' : (v * 100).toFixed(1) + '%'; }

export function handleSummary(data) {
  const m = data.metrics;
  const summary = {
    label: LABEL,
    date: new Date().toISOString(),
    vus: VUS,
    duration: DURATION,
    rps: val(m.http_reqs, 'rate'),
    errors: val(m.http_req_failed, 'rate'),
    etag304: val(m.etag_304_rate, 'rate'),
    redisHit: val(m.redis_hit_rate, 'rate'),
    endpoints: {},
  };
  for (const k of Object.keys(ENDPOINTS)) {
    const t = m[`lat_${k}`];
    summary.endpoints[k] = {
      count: val(m[`n_${k}`], 'count'),
      p50: val(t, 'med'), p95: val(t, 'p(95)'), p99: val(t, 'p(99)'), max: val(t, 'max'),
    };
  }
  const all = m.http_req_duration;
  summary.all = { p50: val(all, 'med'), p95: val(all, 'p(95)'), p99: val(all, 'p(99)') };

  let md = `# k6: ${LABEL}  (${VUS} VUs, ${DURATION})\n\n`;
  md += `طلبات/ثانية: **${summary.rps ? summary.rps.toFixed(1) : '-'}**  |  أخطاء: ${pct(summary.errors)}`
      + `  |  Redis HIT: ${pct(summary.redisHit)}  |  304 عند إعادة التحقق: ${pct(summary.etag304)}\n\n`;
  md += '| Endpoint | requests | p50 ms | p95 ms | p99 ms |\n|---|---:|---:|---:|---:|\n';
  for (const [k, title] of Object.entries(ENDPOINTS)) {
    const e = summary.endpoints[k];
    md += `| ${title} | ${e.count || 0} | ${ms(e.p50)} | ${ms(e.p95)} | ${ms(e.p99)} |\n`;
  }
  md += `| **كل الطلبات** | | ${ms(summary.all.p50)} | ${ms(summary.all.p95)} | ${ms(summary.all.p99)} |\n`;

  const out = {
    stdout: '\n' + md + '\n',
    [`${RESULTS}/${LABEL}.json`]: JSON.stringify(summary, null, 2),
    [`${RESULTS}/${LABEL}.md`]: md,
  };

  if (before) {
    const x = (b, a) => (b && a ? (b / a).toFixed(1) + 'x' : '-');
    let c = `# قبل التحسين مقابل بعده (${VUS} VUs, ${DURATION})\n\n`;
    c += `| | قبل | بعد |\n|---|---:|---:|\n`;
    c += `| طلبات/ثانية | ${before.rps ? before.rps.toFixed(1) : '-'} | ${summary.rps ? summary.rps.toFixed(1) : '-'} |\n`;
    c += `| نسبة الأخطاء | ${pct(before.errors)} | ${pct(summary.errors)} |\n\n`;
    c += '| Endpoint | p50 قبل | p50 بعد | p95 قبل | p95 بعد | p99 قبل | p99 بعد | تحسّن p95 |\n'
       + '|---|---:|---:|---:|---:|---:|---:|---:|\n';
    for (const [k, title] of Object.entries(ENDPOINTS)) {
      const b = before.endpoints[k] || {};
      const a = summary.endpoints[k];
      c += `| ${title} | ${ms(b.p50 || null)} | ${ms(a.p50)} | ${ms(b.p95 || null)} | ${ms(a.p95)} | ${ms(b.p99 || null)} | ${ms(a.p99)} | ${x(b.p95, a.p95)} |\n`;
    }
    c += `| **كل الطلبات** | ${ms(before.all.p50)} | ${ms(summary.all.p50)} | ${ms(before.all.p95)} | ${ms(summary.all.p95)} | ${ms(before.all.p99)} | ${ms(summary.all.p99)} | ${x(before.all.p95, summary.all.p95)} |\n`;
    out[`${RESULTS}/comparison.md`] = c;
    out.stdout += '\n' + c + '\n';
  }
  return out;
}
