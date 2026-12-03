// المتطلب السادس: ضغط متنوع لعرض لوحة Grafana وهي "حيّة":
//  - تصفح المنتجات (أغلب الحمل)، إنشاء طلبات (DB + gRPC + RabbitMQ + بريد)، وطلبات خاطئة عمداً (404) لتظهر الأخطاء.
//   docker compose run --rm k6 run -e DURATION=3m /perf/k6/observe.js
import http from 'k6/http';
import { sleep } from 'k6';
import { Counter } from 'k6/metrics';

const BASE = __ENV.BASE_URL || 'http://localhost:8080';
const DURATION = __ENV.DURATION || '3m';
const J = { headers: { 'Content-Type': 'application/json' } };
const orders = new Counter('orders_created');
const ordersFailed = new Counter('orders_failed');
const serverErrors = new Counter('server_errors');

export const options = {
  scenarios: {
    browse: { executor: 'constant-vus', vus: 20, duration: DURATION, exec: 'browse' },
    buy: { executor: 'constant-arrival-rate', rate: 3, timeUnit: '1s', duration: DURATION,
           preAllocatedVUs: 10, maxVUs: 30, exec: 'buy' },
    mistakes: { executor: 'constant-arrival-rate', rate: 1, timeUnit: '1s', duration: DURATION,
                preAllocatedVUs: 2, exec: 'mistakes' },
  },
  summaryTrendStats: ['med', 'p(95)', 'max'],
};

export function setup() {
  const admin = http.post(`${BASE}/api/v1/auth/login`, JSON.stringify({ username: 'admin', password: 'Admin@12345' }), J).json('accessToken');
  const A = { headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${admin}` } };
  const pid = http.post(`${BASE}/api/v1/products`, JSON.stringify({ name: 'Observability item', price: 9.99, category: 'observe' }), A).json('id');
  http.put(`${BASE}/api/v1/products/${pid}/stock`, JSON.stringify({ quantity: 1000000 }), A);
  const user = `obs${Date.now()}`;
  http.post(`${BASE}/api/v1/auth/register`, JSON.stringify({ username: user, password: 'password123', email: `${user}@example.com` }), J);
  const token = http.post(`${BASE}/api/v1/auth/login`, JSON.stringify({ username: user, password: 'password123' }), J).json('accessToken');
  return { pid, token };
}

function track(res) { if (res.status === 0 || res.status >= 500) serverErrors.add(1); }

export function browse() {
  const r = Math.random();
  if (r < 0.5) track(http.get(`${BASE}/api/v1/products?page=${Math.floor(Math.random() * 5)}&size=20`));
  else if (r < 0.8) track(http.get(`${BASE}/api/v1/products?category=category-0${1 + Math.floor(Math.random() * 9)}`));
  else track(http.get(`${BASE}/api/v1/products?page=0&size=50&sort=price,desc`));
  sleep(0.2);
}

export function buy(d) {
  const res = http.post(`${BASE}/api/v1/orders`, JSON.stringify({ items: [{ productId: d.pid, quantity: 1 }] }),
    { headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${d.token}` } });
  if (res.status === 201) orders.add(1); else ordersFailed.add(1);
  track(res);
}

export function mistakes(d) {
  // 404 (منتج غير موجود) و 401 (بلا توكن): أخطاء العميل، تظهر في لوحة الأخطاء 4xx
  if (Math.random() < 0.5) http.get(`${BASE}/api/v1/products/999999999`);
  else http.get(`${BASE}/api/v1/orders/my`);
}

const v = (m, k) => (m && m.values && m.values[k] !== undefined ? m.values[k] : 0);
export function handleSummary(data) {
  const m = data.metrics;
  const out = `\n# ضغط المراقبة (${DURATION})\n\n` +
    `| المقياس | القيمة |\n|---|---:|\n` +
    `| كل الطلبات | ${v(m.http_reqs, 'count')} |\n` +
    `| طلبات/ثانية | ${v(m.http_reqs, 'rate').toFixed(1)} |\n` +
    `| p95 ms | ${v(m.http_req_duration, 'p(95)').toFixed(1)} |\n` +
    `| طلبات شراء ناجحة | ${v(m.orders_created, 'count')} |\n` +
    `| طلبات شراء فشلت | ${v(m.orders_failed, 'count')} |\n` +
    `| أخطاء خادم (5xx/اتصال) | ${v(m.server_errors, 'count')} |\n`;
  return { stdout: out + '\n', '/perf/results/observe-load.md': out };
}
