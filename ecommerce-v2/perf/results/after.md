# k6: after  (50 VUs, 60s)

طلبات/ثانية: **318.1**  |  أخطاء: 0.0%  |  Redis HIT: 91.0%  |  304 عند إعادة التحقق: 100.0%

| Endpoint | requests | p50 ms | p95 ms | p99 ms |
|---|---:|---:|---:|---:|
| GET /products?category=..&page=.. | 9629 | 46.6 | 109.5 | 154.5 |
| GET /products/{id} | 6409 | 41.4 | 101.6 | 142.3 |
| GET /products/{id} + If-None-Match | 1919 | 32.8 | 76.2 | 118.2 |
| GET /orders/my?sort=createdAt,desc | 6931 | 69.1 | 182.5 | 245.7 |
| GET /orders?size=50&sort=createdAt,desc | 2665 | 226.3 | 378.5 | 454.7 |
| **كل الطلبات** | | 52.0 | 229.9 | 341.5 |
