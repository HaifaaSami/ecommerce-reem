-- تحليل الاستعلامات الأهم بنفس الشكل الذي يولّده Hibernate.
-- التشغيل:  docker compose exec -T db psql -U ecommerce -d ecommerce -f - < perf/explain.sql
\pset pager off
SELECT id AS uid FROM users WHERE username = 'perf_user_7' \gset
SELECT id AS oid FROM orders WHERE customer_id = :uid ORDER BY id LIMIT 1 \gset

\echo '==== Q1: GET /orders/my?sort=createdAt,desc  (طلباتي، الأحدث أولاً)'
EXPLAIN (ANALYZE, BUFFERS, COSTS OFF)
SELECT o.id, o.created_at, o.customer_id, o.reservation_id, o.status, o.total_amount
FROM orders o WHERE o.customer_id = :uid ORDER BY o.created_at DESC OFFSET 0 ROWS FETCH FIRST 10 ROWS ONLY;

\echo '==== Q2: أصناف طلب واحد (هذا الاستعلام يتكرر مرة لكل طلب في الصفحة = N+1)'
EXPLAIN (ANALYZE, BUFFERS, COSTS OFF)
SELECT i.order_id, i.product_id, i.quantity, i.unit_price FROM order_items i WHERE i.order_id = :oid;

\echo '==== Q3: أصناف كل طلبات الصفحة باستعلام واحد (بعد حل N+1 بـ batch fetch)'
EXPLAIN (ANALYZE, BUFFERS, COSTS OFF)
SELECT i.order_id, i.product_id, i.quantity, i.unit_price FROM order_items i
WHERE i.order_id = ANY (ARRAY(SELECT id FROM orders WHERE customer_id = :uid ORDER BY created_at DESC LIMIT 50));

\echo '==== Q4: GET /products?category=Category-07  (عدّ النتائج لتقسيم الصفحات)'
EXPLAIN (ANALYZE, BUFFERS, COSTS OFF)
SELECT count(p.id) FROM products p WHERE upper(p.category) = upper('Category-07');

\echo '==== Q5: GET /orders?sort=createdAt,desc&size=50  (المسؤول: كل الطلبات، الأحدث أولاً)'
EXPLAIN (ANALYZE, BUFFERS, COSTS OFF)
SELECT o.id, o.created_at, o.customer_id, o.status, o.total_amount
FROM orders o ORDER BY o.created_at DESC OFFSET 0 ROWS FETCH FIRST 50 ROWS ONLY;
