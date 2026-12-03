# k6: before  (50 VUs, 60s)

طلبات/ثانية: **206.4**  |  أخطاء: 0.0%  |  Redis HIT: 0.0%  |  304 عند إعادة التحقق: -

| Endpoint | requests | p50 ms | p95 ms | p99 ms |
|---|---:|---:|---:|---:|
| GET /products?category=..&page=.. | 6228 | 158.8 | 282.0 | 358.2 |
| GET /products/{id} | 5192 | 107.4 | 221.1 | 299.9 |
| GET /products/{id} + If-None-Match | 0 | - | - | - |
| GET /orders/my?sort=createdAt,desc | 4360 | 108.7 | 226.0 | 297.1 |
| GET /orders?size=50&sort=createdAt,desc | 1727 | 313.3 | 445.2 | 540.1 |
| **كل الطلبات** | | 135.6 | 329.9 | 419.7 |
