-- =====================================================================
-- بيانات وهمية بحجم كبير لاختبار الأداء (المتطلب الثالث)
--   2,000 زبون  |  20,000 منتج  |  300,000 طلب  |  ~750,000 سطر طلب  |  300,000 إشعار
-- التشغيل (بعد أن يكون التطبيق قد اشتغل مرة واحدة حتى ينشئ Hibernate الجداول):
--   docker compose exec -T db psql -U ecommerce -d ecommerce -f - < perf/seed.sql
-- كلمة مرور كل المستخدمين الوهميين: password123  (perf_user_1 ... perf_user_2000)
-- السكربت لا يُنفَّذ مرتين: إن وجد perf_user_1 يتوقف.
-- =====================================================================
\set ON_ERROR_STOP on
\timing on

DO $$
BEGIN
  IF EXISTS (SELECT 1 FROM users WHERE username = 'perf_user_1') THEN
    RAISE EXCEPTION 'البيانات الوهمية موجودة مسبقاً (perf_user_1). لا داعي لإعادة التشغيل.';
  END IF;
END $$;

CREATE EXTENSION IF NOT EXISTS pgcrypto;

BEGIN;

-- 1) الزبائن: hash واحد BCrypt (متوافق مع BCryptPasswordEncoder في Spring) لكل الحسابات
INSERT INTO users (username, password, role)
SELECT 'perf_user_' || g, h.hash, 'CUSTOMER'
FROM generate_series(1, 2000) g,
     (SELECT crypt('password123', gen_salt('bf', 10)) AS hash) h;

-- 2) المنتجات: 40 تصنيفاً
INSERT INTO products (name, description, price, category)
SELECT 'Product ' || g,
       'Description of product ' || g || ' - ' || md5(g::text),
       round((5 + random() * 995)::numeric, 2),
       'category-' || lpad((1 + g % 40)::text, 2, '0')
FROM generate_series(1, 20000) g;

-- 3) الطلبات: 300,000 طلب موزعة على الزبائن خلال آخر سنة
CREATE TEMP TABLE perf_ids AS
SELECT row_number() OVER (ORDER BY id) AS rn, id FROM users WHERE username LIKE 'perf_user_%';

INSERT INTO orders (customer_id, status, total_amount, created_at, reservation_id)
SELECT u.id,
       (ARRAY['PENDING','CONFIRMED','SHIPPED','DELIVERED','CANCELLED'])[1 + (g % 5)],
       0,
       now() - (random() * interval '365 days'),
       'seed'
FROM generate_series(1, 300000) g
JOIN perf_ids u ON u.rn = 1 + (g % 2000);

-- 4) أسطر الطلبات: من 1 إلى 4 منتجات لكل طلب
INSERT INTO order_items (order_id, product_id, quantity, unit_price)
SELECT o.id,
       p.id,
       1 + (random() * 3)::int,
       p.price
FROM orders o
CROSS JOIN LATERAL generate_series(1, 1 + (o.id % 4)::int) k
JOIN products p ON p.id = (SELECT min(id) FROM products) + ((o.id * 7919 + k * 104729) % 20000)
WHERE o.reservation_id = 'seed';

-- الإجمالي الصحيح لكل طلب
UPDATE orders o SET total_amount = s.total
FROM (SELECT order_id, sum(quantity * unit_price) AS total FROM order_items GROUP BY order_id) s
WHERE s.order_id = o.id AND o.reservation_id = 'seed';

-- 5) إشعار لكل طلب
INSERT INTO notifications (user_id, message, is_read, created_at)
SELECT customer_id, 'Your order #' || id || ' was received (PENDING).', random() < 0.7, created_at
FROM orders WHERE reservation_id = 'seed';

COMMIT;

ANALYZE users; ANALYZE products; ANALYZE orders; ANALYZE order_items; ANALYZE notifications;

SELECT 'users' AS table, count(*) FROM users
UNION ALL SELECT 'products', count(*) FROM products
UNION ALL SELECT 'orders', count(*) FROM orders
UNION ALL SELECT 'order_items', count(*) FROM order_items
UNION ALL SELECT 'notifications', count(*) FROM notifications;
