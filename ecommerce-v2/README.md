# E-commerce Backend — المتطلبات: 1) الواجهات والأمان 2) التواصل بين الخدمات 3) الأداء والتخزين المؤقت 4) المعالجة غير المتزامنة والتحديثات اللحظية 5) التوسع وتوزيع الأحمال 6) المراقبة وتتبّع الأعطال

Spring Boot 3.2 / Java 17 · PostgreSQL · JWT · رفع صور المنتجات · أدوار (CUSTOMER / ADMIN) · OpenAPI · Docker

## التشغيل
```bash
docker compose up --build        # REST على 8080 (+ خدمة المستودع Laravel و gRPC داخل الشبكة)
# أو بدون Docker (يلزم PostgreSQL محلي: قاعدة ecommerce ومستخدم ecommerce/ecommerce):
mvn spring-boot:run              # يتطلب Java 17 و Maven
```
- Swagger UI: http://localhost:8080/swagger-ui.html
- حساب المسؤول الافتراضي: `admin / Admin@12345` (غيّره بمتغيرات `ADMIN_USERNAME` / `ADMIN_PASSWORD`)
- **غيّر `JWT_SECRET`** (32 حرف على الأقل) في docker-compose قبل أي استخدام حقيقي.
- التوثيق: استورد `ecommerce.postman_collection.json` في Postman (فيه طلبات "PROOF" تثبت رفض الوصول).

## تشغيل سريع بدون Docker/PostgreSQL (H2)
انقر مرتين على `run-h2.bat` (أو `set SPRING_PROFILES_ACTIVE=h2` ثم `mvn spring-boot:run`)،
ثم افتح http://localhost:8080/h2-console وأدخل: JDBC URL `jdbc:h2:file:./data/ecommerce-h2` ، User `sa` ، بدون كلمة مرور.

## قاعدة البيانات
PostgreSQL 16 في حاوية مستقلة (`db`) مع volume دائم `pgdata`؛ المخطط في `docs/schema.sql`.
لمعاينة الجداول: `docker compose exec db psql -U ecommerce -d ecommerce -c "\\dt"`
الاختبارات (`mvn test`) تستخدم H2 في الذاكرة فلا تحتاج PostgreSQL.

## الوحدات الأربع
| الوحدة | الحزمة | ملاحظات |
|---|---|---|
| المستخدمون | `ecommerce.user` | تسجيل/دخول/ملفي/قائمة (ADMIN) |
| المنتجات | `ecommerce.product` | قراءة عامة مع صفحات وتصفية؛ إنشاء/تعديل/حذف للمسؤول |
| الطلبات | `ecommerce.order` | الزبون يرى طلباته فقط؛ المسؤول وحده يغيّر الحالة |
| الإشعارات | `ecommerce.notification` | كل مستخدم يرى إشعاراته فقط؛ تُنشأ تلقائياً عند إنشاء/تغيير الطلب |

## الواجهات (REST /api/v1)
| Method | Path | الصلاحية |
|---|---|---|
| POST | /auth/register , /auth/login | عام |
| GET | /users/me | مسجّل |
| GET | /users | ADMIN |
| GET | /products?category=&page=&size=&sort= , /products/{id} | عام |
| POST/PUT/DELETE | /products , /products/{id} | ADMIN |
| POST | /products (multipart: product=JSON + image=ملف) | ADMIN — إضافة منتج مع صورته |
| PUT | /products/{id}/image (multipart: image) | ADMIN — رفع/استبدال الصورة (JPEG/PNG/WEBP حتى 2MB) |
| GET | /products/{id}/image | عام — عرض الصورة |
| PUT | /products/{id}/stock (JSON: `{"quantity": 5}`) | ADMIN — تحديد الكمية المتوفرة في خدمة المستودع (gRPC) |
| POST | /orders | مسجّل (الزبون من التوكن) |
| GET | /orders/my | مسجّل |
| GET | /orders/{id} | صاحب الطلب أو ADMIN، غير ذلك 403 |
| GET | /orders | ADMIN |
| PATCH | /orders/{id}/status | ADMIN |
| GET | /notifications , PATCH /notifications/{id}/read | مسجّل (إشعاراته فقط) |
| POST | /notifications | ADMIN |

أخطاء موحدة: `{timestamp, status, error, message, path, fieldErrors?}`.
رموز الحالة: 201 للإنشاء، 422 فشل التحقق من المدخلات، 400 طلب مشوَّه، 401 بلا توكن، 403 بلا صلاحية، 404، 409 تعارض (اسم مكرر / كمية غير كافية)، 429 كثرة محاولات الدخول، 503 المستودع لا يرد.

## الأمان
- JWT موقّع HS256، صلاحية 60 دقيقة، جلسات stateless.
- كلمات المرور BCrypt ولا تظهر في أي استجابة (DTOs).
- التسجيل العام يعطي دور CUSTOMER دائماً؛ ADMIN فقط من التهيئة.
- `customerId` يؤخذ من التوكن، والسعر والإجمالي والحالة تُحسب في الخادم.
- تحديد محاولات الدخول: 5 محاولات فاشلة/5 دقائق لكل (مستخدم + IP) ثم 429.
- ترويسات أمان: HSTS, CSP, X-Frame-Options, X-Content-Type-Options, Referrer-Policy.
- تحقق من المدخلات (`@Valid`) وحد أقصى لحجم الصفحة (100).

## الاختبارات
`mvn test` ← `SecurityIntegrationTest` يثبت: 401 بلا توكن، 403 عند قراءة طلب غيرك، 403 عند تغيير الحالة بدون صلاحية، منع رفع الصلاحيات، عدم تسريب كلمة المرور، 429 عند التخمين.

## استقلال الوحدات
لا تقرأ وحدة جداول وحدة أخرى: الطلبات تسأل `ProductCatalog` (وحدة المنتجات) وترسل الإشعارات عبر `NotificationService`،
والإشعارات تسأل `UserDirectory` (وحدة المستخدمين). كل وحدة تحتفظ بمستودعاتها (Repositories) لنفسها.

---

# المتطلب الثاني: التواصل بين الخدمات (gRPC)

## الفكرة
المخزون خرج من التطبيق إلى **خدمة مستقلة** (`warehouse`) مكتوبة بإطار مختلف (**Laravel**) ولها قاعدة بيانات خاصة (`inventory-db`).
التطبيق الأساسي (**Spring Boot**) لا يقرأ قاعدة بيانات المستودع أبداً، بل يسأل الخدمة عبر **gRPC**.
العقد المشترك هو الملف `proto/inventory.proto`: Java يُولَّد منه عند بناء Spring، و PHP عند بناء صورة المستودع.

```
 العميل ──REST/JWT──▶ Spring Boot (ecommerce) ──gRPC (proto)──▶ Laravel + RoadRunner (warehouse)
                         │                                         │
                    db (PostgreSQL)                        inventory-db (PostgreSQL)
```

## العقد (4 عمليات)
| العملية | الاستخدام |
|---|---|
| `GetQuantity` | كم بقي من المنتجات؟ (تُستعمل في عرض المنتج، نداء واحد لعدة منتجات) |
| `ReserveStock` | حجز كميات كل منتجات الطلب في نداء واحد: إما أن تُحجز كلها أو لا شيء |
| `ReleaseStock` | إرجاع ما حُجز (عند فشل الحفظ أو إلغاء الطلب). آمن للتكرار |
| `SetStock` | تحديد الكمية المتوفرة لمنتج (إدارة المخزون من واجهة المسؤول) |

## التدفقان في التطبيق
- **عرض تفاصيل المنتج:** `GET /products/{id}` يسأل المستودع ويعرض `availableQuantity` و`stockStatus` (IN_STOCK / OUT_OF_STOCK / UNAVAILABLE).
- **إدارة المخزون:** `PUT /products/{id}/stock` (للمسؤول) ← `SetStock` في المستودع (upsert ذري). حذف منتج يضبط كميته 0 في المستودع (أفضل جهد).
- **إنشاء الطلب:** حجز واحد لكل الأصناف ← موافقة: يُحفظ الطلب ← رفض (409): لا يُنشأ الطلب.

## حالات الفشل
| الحالة | ما يحدث |
|---|---|
| الكمية غير كافية | `409` برسالة واضحة (المنتج، المطلوب، المتوفر)، ولا يُنشأ الطلب ولا يتغير المخزون |
| فشل الحفظ بعد الحجز | `afterCompletion` في المعاملة يستدعي `ReleaseStock` فتعود الكمية |
| إلغاء طلب (CANCELLED) | بعد نجاح الحفظ تُرجَع الكمية المحجوزة للمستودع |
| المستودع متوقف/بطيء | مهلة 2 ثانية لكل نداء (`INVENTORY_GRPC_TIMEOUT_MS`): إنشاء الطلب ← `503` برسالة واضحة، وعرض المنتج يستمر بدون كمية (`UNAVAILABLE`) |
| ضياع رد الحجز بسبب المهلة | يُضاف الإرجاع إلى الطابور (انظر أدناه) فيُنفَّذ خلال ثوانٍ، والمستودع يسجّل الحجز "ملغى" حتى لا ينجح لاحقاً |
| فشل `ReleaseStock` لأن المستودع متوقف | يُحفظ في جدول `pending_releases` (Outbox) ويعيد `ReleaseRetryJob` المحاولة كل 10 ثوانٍ (`INVENTORY_RELEASE_RETRY_MS`) حتى ينجح؛ العملية آمنة للتكرار |

## الـ Race Condition (آخر قطعة)
في المستودع يتم الخصم بجملة ذرية واحدة داخل معاملة:
`UPDATE inventory SET quantity = quantity - ? WHERE product_id = ? AND quantity >= ?`
فإذا وصل طلبان معاً على آخر قطعة، ينجح أحدهما (يتأثر صف) ويفشل الآخر (لا يتأثر شيء). وفي القاعدة قيد `CHECK (quantity >= 0)` كشبكة أمان.
الأصناف تُقفل بترتيب ثابت لمنع الـ deadlock، ومعرّف الحجز UUID يجعل الحجز/الإرجاع آمنين للتكرار.

## كيف تجرّب
```bash
docker compose up --build                 # أول مرة تأخذ وقتاً (تنزيل PHP/Laravel/RoadRunner)

# 1) أنشئ منتجاً من Swagger (رقمه مثلاً 1) ثم حدّد كميته كمسؤول: PUT /api/v1/products/1/stock  {"quantity": 5}
#    (أو من الطرفية: docker compose exec warehouse php artisan stock:set 1 5)
docker compose exec warehouse php artisan stock:list     # لمشاهدة قاعدة المستودع مباشرة

# 2) GET /api/v1/products/1  ← يظهر availableQuantity = 5
# 3) POST /api/v1/orders بكمية 2 ← 201 ثم تصبح الكمية 3
# 4) POST /api/v1/orders بكمية 10 ← 409 (كمية غير كافية)
# 5) إثبات التزامن (Git Bash):
bash scripts/race-test.sh                 # المتوقع: 1×201 و 9×409 (يطبع PASS/FAIL)
# 6) إثبات توقف المستودع:
docker compose stop warehouse             # ثم POST /orders ← 503 ، و GET /products/1 ← stockStatus: UNAVAILABLE
docker compose start warehouse
```

## هيكل خدمة المستودع (Laravel)
مجلد `warehouse/` يحوي **كودنا فقط** (الخدمة، الهجرة، أوامر artisan، إعداد RoadRunner). هيكل Laravel 12 نفسه (`artisan`, `composer.json`, `vendor`...) يُنشأ داخل صورة Docker عند البناء بالأمر `composer create-project laravel/laravel` (انظر `warehouse/Dockerfile`)، ثم يُنسخ كودنا فوقه. لذلك يحتاج أول بناء إلى إنترنت.
للحصول على المشروع الكامل كملفات (مثلاً لعرضه على المعيدة) بعد أول بناء ناجح:
```bash
docker compose up -d --build
docker compose cp warehouse:/app ./warehouse-full   # المشروع الكامل (Laravel + كودنا) كملفات
```

## حدود معروفة
- **الطابور (Outbox) داخل قاعدة بيانات التطبيق الأساسي:** إن توقف المستودع طويلاً تبقى الكميات المحجوزة معلّقة حتى يعود، ثم تُرجَع تلقائياً. لا يوجد حد أقصى لعدد المحاولات.
- حذف منتج يضبط كميته 0 في المستودع ولا يحذف صفه (يبقى سجل بكمية صفر).

---

# المتطلب الثالث: الأداء والتخزين المؤقت (Performance & Caching)

## الصورة الكاملة
```
                       ┌──────────── Redis (كاش المنتجات + read-your-writes)
 العميل ──REST/ETag──▶ Spring Boot ──── كتابة + قراءة حديثة ───▶ db (primary)
                       │                                          │ streaming replication (WAL)
                       └──── معاملات readOnly ──────────────────▶ db-replica (hot standby، قراءة فقط)
```

| التحسين | أين في الكود | مفتاح التشغيل (وضع "قبل") |
|---|---|---|
| فهارس بعد تحليل EXPLAIN | `config/db/PerformanceIndexes.java` | `DB_PERF_INDEXES=false` |
| حل N+1 | `hibernate.default_batch_fetch_size` في `application.properties` | `BATCH_FETCH_SIZE=1` |
| نسخة القراءة + اقرأ ما كتبته | `config/db/*` | `DB_REPLICA_URL=` (فارغ) |
| Redis للمنتجات | `product/ProductCache.java` | `CACHE_ENABLED=false` |
| ETag / 304 | `config/HttpCachingConfig.java` | `ETAG_ENABLED=false` |

كل تحسين له مفتاح، فنقيس "قبل" و"بعد" **بنفس الكود ونفس البيانات** (`docker-compose.before.yml` يطفئها كلها).

## 1) بيانات وهمية بحجم كبير
`perf/seed.sql`: ‏2,000 زبون، 20,000 منتج في 40 تصنيفاً، **300,000 طلب**، ‏~750,000 سطر طلب، 300,000 إشعار (≈ 12 ثانية).
كل المستخدمين `perf_user_1 … perf_user_2000` بكلمة مرور `password123` (hash من نوع BCrypt متوافق مع Spring، مولَّد بـ pgcrypto).

## 2) تحليل الاستعلامات البطيئة بـ EXPLAIN ANALYZE
`perf/explain.sql` يشغّل الاستعلامات كما يولّدها Hibernate. النتائج الكاملة في `docs/perf/explain-before.txt` و `explain-after.txt`.

| الاستعلام | قبل | الخطة قبل | بعد | الخطة بعد | الحل |
|---|---:|---|---:|---|---|
| أصناف طلب واحد `order_items WHERE order_id=?` | **26.1 ms** | Parallel Seq Scan على 750k سطر | **0.02 ms** | Index Scan | `idx_order_items_order` (PostgreSQL لا يفهرس الـ FK تلقائياً) |
| أصناف 50 طلباً دفعة واحدة | 106 ms | Seq Scan | 0.12 ms | Index Scan | نفس الفهرس + batch fetch |
| المسؤول: كل الطلبات الأحدث أولاً | **42.2 ms** | Seq Scan + ترتيب 300k | **0.68 ms** | Index Scan | `idx_orders_created` |
| عدّ منتجات تصنيف (`IgnoreCase`) | 3.9 ms | Seq Scan (الفهرس العادي لا يُستعمل مع `upper()`) | 0.54 ms | Bitmap Index Scan | `idx_products_category_upper` على `upper(category)` |
| طلباتي الأحدث أولاً | 0.15 ms | Bitmap + Sort | 0.05 ms | Index Scan بلا ترتيب | `idx_orders_customer_created (customer_id, created_at DESC)` |

**ملاحظة مهمة:** الفهرس الموجود على `category` لم يكن يُستعمل أبداً، لأن `findByCategoryIgnoreCase` يولّد `upper(category) = upper(?)`، والفهرس العادي لا يصلح لتعبير. الحل فهرس على التعبير نفسه.

## 3) مشكلة N+1
`Order.items` هي `@ElementCollection(fetch = EAGER)`. عند جلب صفحة طلبات، Hibernate ينفّذ استعلاماً للطلبات **ثم استعلاماً لأصناف كل طلب على حدة**:
صفحة من 50 طلباً = 1 + 50 استعلاماً، وكل واحد منها كان Seq Scan بـ 26ms ⇒ أكثر من **ثانية** للصفحة الواحدة.

الحل: `hibernate.default_batch_fetch_size=100` ⇒ أصناف كل طلبات الصفحة باستعلام واحد `WHERE order_id = ANY(?)`.
لم نستعمل `JOIN FETCH` لأنه مع تقسيم الصفحات يجعل Hibernate يحمّل كل النتائج في الذاكرة ثم يقطعها (تحذير HHH90003004).

**الإثبات:** شغّل مع `HIBERNATE_STATS=true` وانظر السطر `JDBC statements` في السجل:
```bash
HIBERNATE_STATS=true docker compose -f docker-compose.yml -f docker-compose.before.yml up -d app1 app2 app3
# اطلب GET /api/v1/orders?size=50 كمسؤول ثم:
docker compose logs app1 app2 app3 | grep "JDBC statements"      # قبل: ~52 استعلاماً (1 + 1 count + 50)
HIBERNATE_STATS=true docker compose up -d app1 app2 app3          # بعد: 3 استعلامات (الطلبات + count + الأصناف)
```

## 4) نسخة القراءة (Read Replica)
- `db-replica` حاوية PostgreSQL تنسخ `db` بـ `pg_basebackup` أول مرة، ثم تستقبل كل تغيير لحظياً (streaming replication). ترفض أي كتابة.
- التوجيه في `ReadReplicaConfig`: المعاملات `@Transactional(readOnly = true)` ⇒ النسخة، وكل شيء آخر ⇒ الأساسية.
  `LazyConnectionDataSourceProxy` ضروري حتى يُختار الاتصال **بعد** أن يعرف Spring أن المعاملة readOnly.
- ما يُقرأ من النسخة: طلباتي، كل الطلبات (المسؤول)، تفاصيل طلب، الإشعارات. وما يبقى على الأساسية: كل الكتابات، تسجيل الدخول، والسعر وقت إنشاء الطلب.

**"المستخدم يرى ما أنشأه للتو" (read-your-writes):** النسخة قد تتأخر بضع مللي ثوانٍ. لذلك:
أي طلب كتابة (POST/PUT/PATCH/DELETE) من مستخدم ⇒ نسجّل في Redis المفتاح `ryw:user:{id}` لمدة 5 ثوانٍ،
وكل قراءات هذا المستخدم خلالها تذهب للأساسية (وترجع الترويسة `X-Read-From: primary (read-your-writes)`).
التسجيل يتم **قبل** تنفيذ الكتابة حتى لا يسبقه طلب القراءة التالي. وإن تعطّل Redis نقرأ من الأساسية (الصحة قبل السرعة).
باقي المستخدمين يقرؤون من النسخة، ولا يضرهم تأخير مللي ثوانٍ في رؤية طلب شخص آخر.

**الإثبات:** `bash perf/replica-check.sh` (حالة الـ replication، رفض الكتابة، و5 طلبات تُقرأ فوراً بعد إنشائها).

## 5) التخزين المؤقت في Redis — ما الذي يجوز تخزينه وما الذي لا يجوز؟
| يُخزَّن ✅ | لماذا | المدة |
|---|---|---|
| تفاصيل المنتج (اسم، سعر، وصف، صورة) | يُقرأ كثيراً جداً، يتغير نادراً، عام لكل الزوار | 10 دقائق |
| صفحات قائمة المنتجات (أول 20 صفحة لكل تصنيف/ترتيب) | أكثر طلب تكراراً | 60 ثانية |

| لا يُخزَّن ❌ | لماذا |
|---|---|
| الكمية المتوفرة | تتغير مع كل طلب؛ كمية قديمة تضلل الزبون. تُسأل خدمة المستودع في كل مرة وتُدمج مع بيانات الكاش |
| السعر عند إنشاء الطلب | يجب أن يكون الحقيقي لحظة الشراء ⇒ `ProductCatalog` يقرأ من القاعدة مباشرة |
| الطلبات والإشعارات | خاصة بكل مستخدم، وتتغير باستمرار، والخطأ فيها تسريب بيانات |
| المستخدمون، كلمات المرور، التوكنات | حساسة |

**سياسة الحذف عند التعديل** (`ProductCache`):
- **تعديل / صورة جديدة / إنشاء:** نكتب النسخة الجديدة مكان القديمة فوراً (write-through) ⇒ التعديل يظهر فوراً للجميع.
- **حذف:** نضع علامة "محذوف" (tombstone) بدل حذف المفتاح ⇒ لا يستطيع قارئ متأخر إرجاع المنتج المحذوف للكاش.
- **القوائم:** رقم إصدار `products:list:ver` جزء من اسم كل مفتاح قائمة. أي تعديل يزيده ⇒ كل الصفحات القديمة لم تعد تُقرأ وتنتهي وحدها بالـ TTL (بلا `KEYS *` الذي يجمّد Redis).
- **القارئ لا يفسد الكاش:** عند MISS يقرأ من **الأساسية** لا من النسخة (حتى لا يخزّن نسخة متأخرة)، ويكتب بـ `SET NX` (لا يكتب فوق قيمة موجودة).
- Redis بـ `maxmemory 128mb` و `allkeys-lru`، وكل مفتاح له TTL. إن توقف Redis يستمر التطبيق من القاعدة (مهلة 300ms).
- الترويسة `X-Cache: HIT|MISS` تبيّن مصدر البيانات.

## 6) ETag و 304
`ShallowEtagHeaderFilter` على `GET /api/v1/products/**`: الخادم يرسل `ETag` (بصمة الجسم) و `Cache-Control: no-cache`،
والعميل يعيدها في `If-None-Match`، فإن لم يتغير شيء يرد الخادم **304 بلا جسم**.
البصمة تُحسب على الجسم كاملاً بما فيه الكمية، فلا يمكن أن يأخذ العميل 304 على بيانات تغيّرت (منتج أو مخزون).
التكلفة: الخادم ما زال يجهّز الجسم ليحسب البصمة، لكنه رخيص لأنه من Redis، والتوفير في الشبكة وعند العميل.

**الإثبات:** `bash perf/freshness-test.sh` — MISS ثم HIT، ‏304 بحجم 0 بايت، تعديل المسؤول يظهر فوراً للزائر في التفاصيل والقائمة، الـ ETag القديم يعطي 200 بعد التعديل، تغيّر الكمية يغيّر الـ ETag، والحذف يعطي 404 فوراً.

## 7) اختبار الضغط بـ k6 (قبل وبعد)
`perf/k6/load.js`: 50 مستخدماً متزامناً (تسخين 15 ثانية + 60 ثانية حمل ثابت). خليط واقعي:
35% قوائم منتجات، 30% تفاصيل منتج (80% منها على 200 منتج مشهور، ومع `If-None-Match` إن سبق رؤيته)، 25% طلباتي، 10% كل الطلبات (مسؤول).

```bash
# 0) أول مرة: شغّل المشروع ثم البيانات الوهمية
docker compose up -d --build
docker compose exec -T db psql -U ecommerce -d ecommerce -f - < perf/seed.sql

# 1) قبل التحسين
docker compose -f docker-compose.yml -f docker-compose.before.yml up -d
docker compose run --rm k6 run -e LABEL=before /perf/k6/load.js
docker compose exec -T db psql -U ecommerce -d ecommerce -f - < perf/explain.sql > docs/perf/explain-before.txt

# 2) بعد التحسين
docker compose up -d
docker compose run --rm k6 run -e LABEL=after /perf/k6/load.js       # يطبع جدول المقارنة أيضاً
docker compose exec -T db psql -U ecommerce -d ecommerce -f - < perf/explain.sql > docs/perf/explain-after.txt

# 3) الإثباتات
bash perf/freshness-test.sh
bash perf/replica-check.sh
```
النتائج تُكتب في `perf/results/`: ‏`before.md` ، `after.md` ، و **`comparison.md`** (p50 / p95 / p99 لكل endpoint قبل وبعد).
أثناء الاختبار افتح طرفية ثانية على `docker stats` لترى من يتعب (CPU لكل حاوية).

### النتائج (50 مستخدماً متزامناً، 60 ثانية حمل ثابت، نفس الجهاز ونفس البيانات)

| | قبل | بعد |
|---|---:|---:|
| طلبات/ثانية | 97.1 | **363.4** (×3.7) |
| نسبة الأخطاء | 0.0% | 0.0% |
| Redis HIT | — | 91.4% |
| 304 عند إعادة التحقق (2196 طلباً) | — | 100% |

| Endpoint | p50 قبل | p50 بعد | p95 قبل | p95 بعد | p99 قبل | p99 بعد | تحسّن p95 |
|---|---:|---:|---:|---:|---:|---:|---:|
| GET /products?category=..&page=.. | 333.6 | 28.9 | 749.1 | 66.8 | 3306.5 | 92.6 | **11.2x** |
| GET /products/{id} | 241.2 | 25.2 | 627.3 | 61.1 | 2664.6 | 85.3 | **10.3x** |
| GET /products/{id} + If-None-Match (304) | - | 20.9 | - | 47.9 | - | 64.7 | - |
| GET /orders/my?sort=createdAt,desc | 254.8 | 61.6 | 648.1 | 186.7 | 2777.7 | 260.7 | 3.5x |
| GET /orders?size=50&sort=createdAt,desc | 593.7 | 221.1 | 1249.4 | 382.3 | 3778.6 | 465.6 | 3.3x |
| **كل الطلبات** | 293.5 | 33.8 | 818.6 | 231.5 | 3179.1 | 346.8 | 3.5x |

(الأزمنة بالمللي ثانية. الملفات الكاملة: `perf/results/before.json` ، `after.json` ، `comparison.md`)

> **تكرار القياس:** قياس سابق على نفس الجهاز (8 تشرين الثاني) أعطى 137 → 299 طلباً/ثانية، و p95 الكلي 537 → 282ms.
> الاتجاه نفسه في المرتين، والأرقام تختلف لأن كل الحاويات و k6 تتقاسم معالج اللابتوب نفسه،
> والقياس "قبل" يبدأ بعد إعادة تشغيل التطبيق مباشرة (JVM وذاكرة PostgreSQL باردتان)، وهذا يرفع الـ p99 تحديداً.

**إثبات N+1** (`HIBERNATE_STATS=true`، طلب `GET /orders?size=50` واحد): بعد التحسين **3 استعلامات JDBC** فقط
(الطلبات + count + أصناف الخمسين طلباً معاً) بزمن تنفيذ ≈ 21ms في القاعدة، بدل استعلام لكل طلب.

### تفسير النتائج
- **النظام يخدم أكثر من ضعف الطلبات بزمن أقل.** k6 هنا "نموذج مغلق": 50 مستخدماً كل واحد يرسل طلبه التالي حين يصله الرد.
  فبعد التحسين وصل للخادم 3.7 ضعف الحمل، ومع ذلك انخفض p50 الكلي من 294ms إلى 34ms. أي أن المقارنة ظالمة لـ"بعد"، والتحسن الحقيقي أكبر من النسب في الجدول.
- **المنتجات (×10–11 في p95):** أكثر من 90% من القراءات صارت من Redis فلا تلمس PostgreSQL. ما بقي من زمنها هو سؤال خدمة المستودع (gRPC → PHP)
  عن الكمية، وهذا مقصود لأن الكمية لا تُخزَّن. وإعادة التحقق بالـ ETag أعطت 304 في كل الحالات (2196 من 2196) بلا جسم.
- **الطلبات (×3.3–3.5) تحسنت أقل من المنتجات، ولهذا ثلاثة أسباب:**
  1. لا تُخزَّن في Redis عمداً (خاصة بكل مستخدم وتتغير باستمرار)، فكل طلب يذهب للقاعدة.
  2. تقسيم الصفحات يحتاج `count(*)`، والمسؤول يعدّ 300 ألف طلب في كل مرة. هذا معظم الـ 21ms، والفهارس لا تلغيه.
  3. في "بعد" تتنافس طلبات أكثر بـ 3.7 مرات على نفس المعالج: التطبيق، والقاعدتان، وRedis، والمستودع، وk6 نفسه كلها على نفس الجهاز.
- **قبل التحسين كان الـ p99 أكثر من 10 أضعاف الـ p50** (3179 مقابل 294ms): الطلبات الثقيلة (N+1 + Seq Scan) تحجز اتصالات Hikari العشرة،
  فتنتظر خلفها حتى طلبات المنتجات الخفيفة. لذلك تحسنت المنتجات كثيراً حين خفّ الضغط عن القاعدة، وليس بسبب الكاش وحده.
- **التحسين التالي لو أردنا:** استعمال `Slice` بدل `Page` في صفحات الطلبات، فلا يُنفَّذ `count` أبداً (الواجهة تعرض "التالي" بدل "صفحة 3 من 6000").
  وكاش قصير جداً (ثانية واحدة) لكميات المخزون في عرض القوائم فقط.

### السلوك المتوقَّع أثناء الاختبار وتفسيره
- **قبل:** حاوية `db` تقارب 100% CPU، و `GET /orders` و `/orders/my` هما الأبطأ بفارق كبير (كل صفحة = عشرات الـ Seq Scan على 750 ألف سطر).
  الطلبات تنتظر اتصالاً من مجمّع الاتصالات (Hikari، 10 اتصالات)، فيرتفع **p99 أكثر بكثير من p50** وتتأثر حتى طلبات المنتجات الخفيفة
  لأنها تنتظر في نفس الطابور. هذا هو "الذيل الطويل": المتوسط يبدو مقبولاً لكن بعض الزبائن ينتظرون ثوانٍ.
- **بعد:** ‏`db` شبه خامل، والقراءات الثقيلة موزعة على `db-replica`، والمنتجات تأتي من Redis (HIT > 90%) فلا تلمس القاعدة،
  وإعادة التحقق تعطي 304. عدد الطلبات في الثانية يرتفع لأن كل مستخدم افتراضي ينهي طلبه أسرع.
- **ما لم يتحسن كثيراً:** تفاصيل المنتج ما زالت تسأل خدمة المستودع (gRPC → PHP) عن الكمية في كل طلب، عن قصد،
  لأن الكمية لا يجوز تخزينها. هذا الآن الجزء الأبطأ في `GET /products/{id}`، وهو الحد التالي للتحسين لو أردنا (مثلاً كاش لثانية واحدة فقط).

## ملفات المتطلب الثالث
```
perf/seed.sql               بيانات وهمية (300k طلب)
perf/explain.sql            EXPLAIN ANALYZE للاستعلامات المهمة
perf/k6/load.js             اختبار الضغط + تقرير المقارنة
perf/freshness-test.sh      إثبات: الكاش، 304، التعديل يظهر فوراً
perf/replica-check.sh       إثبات: النسخة تعمل، ترفض الكتابة، read-your-writes
docs/perf/explain-*.txt     خطط التنفيذ قبل/بعد
docker-compose.before.yml   وضع "قبل التحسين" للقياس
src/main/java/ecommerce/config/db/   التوجيه للنسخة، read-your-writes، الفهارس
src/main/java/ecommerce/product/ProductCache.java   كاش Redis وسياسة الإبطال
src/main/java/ecommerce/config/HttpCachingConfig.java   ETag
```

---

# المتطلب الرابع: المعالجة غير المتزامنة والتحديثات اللحظية (Asynchronous Queues & Real-Time)

## الصورة الكاملة
```
 الزبون ── POST /orders ──▶ Spring Boot ── معاملة واحدة ──▶ PostgreSQL: orders + outbox_events
     ▲          (رد فوري، لا ينتظر البريد)                              │
     │                                                  OutboxRelay (كل 200ms) + publisher confirms
     │                                                                  ▼
     │                                         RabbitMQ: exchange "orders.events" (topic)
     │                                     ┌──── order.created ────┴──── order.# ────┐
     │                                     ▼                                          ▼
     │                          email.order-created                        realtime.<لكل نسخة>
     │                                     │                                          │
     │                           email-worker (Node.js)                  RealtimeEventListener
     │                      ├ نجاح → SMTP (بريد حقيقي) + ack                         │
     │                      ├ فشل → .retry (5 ثوانٍ) → يعود للطابور                    ▼
     │                      └ 5 محاولات فاشلة → .dlq                    WebSocket / STOMP (/ws)
     │                                                                ├ /topic/orders/{id}  (صاحب الطلب/المسؤول)
     └──────────────────── صفحة متابعة الطلب ◀────────────────────────┤
                             لوحة المسؤول ◀─────────────────────────────┘ /topic/admin/orders (المسؤول فقط)
```

## 1) نشر الحدث: التطبيق يرد بدون انتظار
- `OrderService.create` و `changeStatus` يستدعيان `OrderEventPublisher`، الذي **لا يتصل بـ RabbitMQ أبداً**.
  هو فقط يكتب صفاً في جدول `outbox_events` **داخل نفس معاملة الطلب** (`Propagation.MANDATORY`).
- `OutboxRelay` في الخلفية (كل 200ms) يأخذ الصفوف غير المنشورة (`FOR UPDATE SKIP LOCKED`)، ينشرها كرسائل
  **persistent**، وينتظر تأكيد RabbitMQ (`waitForConfirmsOrDie`) قبل أن يعلّمها منشورة.

**لماذا Outbox وليس `rabbitTemplate.send()` مباشرة؟**
| النشر المباشر | Outbox |
|---|---|
| إن نجح حفظ الطلب وفشل النشر ⇒ طلب بلا بريد (حدث ضائع) | الطلب والحدث يُحفظان معاً أو لا يُحفظ شيء |
| إن كان RabbitMQ متوقفاً ⇒ إنشاء الطلب ينتظر أو يفشل | الطلب يُنشأ عادياً، والحدث يُنشر حين يعود RabbitMQ |
| الرد ينتظر شبكة RabbitMQ | الرد لا ينتظر شيئاً خارج القاعدة |

## 2) العامل (Worker) المستقل: `email-worker/`
خدمة **Node.js منفصلة** (حاوية خاصة بها) تستهلك `email.order-created` وترسل بريد تأكيد حقيقياً عبر SMTP (nodemailer).
- **خدمة البريد:** افتراضياً Mailpit (صندوق محلي http://localhost:18025). لبريد خارجي حقيقي (Gmail أو Mailtrap) انسخ
  `.env.example` إلى `.env` وضع بيانات SMTP، ثم `docker compose up -d email-worker`.
- **عنوان المستلم:** حقل `email` الجديد عند التسجيل (`POST /auth/register`). الحسابات القديمة بلا بريد ⇒ `MAIL_FALLBACK_TO`.

## 3) عدم ضياع الرسائل + إعادة المحاولة + DLQ
| الآلية | ماذا تضمن |
|---|---|
| طوابير `durable` + رسائل `persistent` + volume لـ RabbitMQ | الرسالة تبقى حتى لو توقف العامل أو أُعيد تشغيل RabbitMQ |
| `ack` يدوي **بعد** نجاح الإرسال فقط | إن مات العامل أثناء الإرسال تعود الرسالة للطابور وحدها |
| `prefetch=5` | العامل لا يسحب أكثر مما يعالجه، والباقي ينتظر بأمان في RabbitMQ |
| فشل ⇒ `email.order-created.retry` (TTL = 5 ثوانٍ، ثم dead-letter يعيدها للطابور) | إعادة المحاولة بعد تأخير، بدون حلقة سريعة تُغرق خدمة البريد |
| المحاولة الخامسة ⇒ `email.order-created.dlq` مع `x-last-error` و `x-failed-at` | الرسائل الفاشلة دائماً **لا تُحذف ولا تعلق**، وتُفحص لاحقاً |
| JSON تالف ⇒ `nack` بدون requeue ⇒ DLX ⇒ DLQ | رسالة سامة (poison) لا توقف الطابور |
| `eventId` يُحفظ في Redis بعد الإرسال | الضمان "مرة على الأقل"، فإن تكرر حدث لا يُرسل البريد مرتين |
| إعادة معالجة الـ DLQ: `docker compose exec email-worker node replay-dlq.js` | بعد إصلاح السبب تُعاد الرسائل للطابور |
| `SIGTERM` ⇒ يتوقف عن الأخذ، ينهي ما بيده، يغلق | `docker compose stop` آمن تماماً |

ملاحظة: **التطبيق هو المصدر الوحيد لتعريف الطوابير** (`MessagingConfig`)، والعامل ينتظر حتى توجد. هذا يمنع اختلاف الإعدادات بين الطرفين،
ويعني أن الطلبات التي تُنشأ والعامل متوقف تجد طابورها جاهزاً فلا تضيع.

## 4) التحديثات اللحظية: WebSocket + STOMP
- نقطة الاتصال `ws://localhost:8080/ws` (`WebSocketConfig`)، بنفس الأصول المسموحة في CORS.
- **القنوات:**
  - `/topic/orders/{id}`: صفحة متابعة الطلب: نوع الحدث، الحالة الجديدة والسابقة، الوقت (بلا بريد ولا بيانات شخصية).
  - `/topic/admin/orders`: لوحة المسؤول: الطلب الجديد (الزبون، الإجمالي، عدد القطع) وكل تغيير حالة.
- `RealtimeEventListener`: لكل نسخة من التطبيق طابور مؤقت `realtime.*` مربوط بـ `order.#`. فلو شغّلنا عدة نسخ خلف موازن حمل،
  الحدث يصل لكل النسخ وكل نسخة تبثه لمتصفحاتها (الزبون والمسؤول قد يكونان على نسختين مختلفتين).

## 5) الصلاحيات قبل الاشتراك: `StompAuthInterceptor`
المتصفح لا يستطيع إرسال ترويسة `Authorization` مع مصافحة WebSocket، لذلك المصافحة مفتوحة، **والفحص يتم على مستوى STOMP**:
| الإطار | الفحص |
|---|---|
| `CONNECT` | يجب أن يحمل `Authorization: Bearer <JWT>` صالحاً (نفس `JwtService` الخاص بالـ REST)، وإلا يُرفض الاتصال |
| `SUBSCRIBE /topic/admin/orders` | `ADMIN` فقط، وإلا `ERROR: Admin channel: ADMIN role required` |
| `SUBSCRIBE /topic/orders/{id}` | صاحب الطلب أو `ADMIN`، وإلا `ERROR: Not your order` (نفس الرسالة للطلب غير الموجود: لا نكشف وجود طلبات الآخرين) |
| `SUBSCRIBE` لأي وجهة أخرى | مرفوض |
| `SEND` | مرفوض دائماً: العملاء يستقبلون فقط، والخادم وحده ينشر |

فحص ملكية الطلب يقرأ من **القاعدة الأساسية** لا من النسخة: الزبون يشترك بعد إنشاء طلبه بمللي ثوانٍ، والنسخة قد لا تكون استلمته بعد.

## 6) صفحات العرض (بدون أي مكتبة خارجية)
`src/main/resources/static/realtime/`: `index.html`، `customer.html` (متابعة الطلب)، `admin.html` (لوحة المسؤول)،
و `stomp-mini.js` (عميل STOMP صغير مكتوب يدوياً فوق WebSocket).
الصفحتان تجلبان الحالة الحالية عبر REST أولاً، ثم تشتركان للتحديثات اللحظية.

## التشغيل والإثباتات (Git Bash، من مجلد ecommerce-v2)
```bash
docker compose up -d --build
until curl -s -o /dev/null localhost:8080/api/v1/products; do echo "waiting..."; sleep 3; done

bash async/worker-stop-test.sh     # إيقاف العامل وتشغيله لا يضيّع أي بريد
bash async/dlq-test.sh             # 5 محاولات ثم DLQ
bash async/realtime-setup.sh       # يجهّز العرض اللحظي ويطبع الخطوات
```
| الإثبات المطلوب | كيف |
|---|---|
| إيقاف العامل ثم تشغيله لا يضيّع أي بريد | `worker-stop-test.sh`: 3 طلبات والعامل متوقف ⇒ تنتظر في الطابور، 0 بريد ⇒ تشغيله ⇒ 3 بريد |
| التطبيق يرد بدون انتظار | نفس السكربت يطبع زمن رد كل `POST /orders` والعامل متوقف |
| الطلب الجديد يظهر فوراً في لوحة المسؤول | `realtime-setup.sh` ثم افتح `admin.html` و `customer.html` وأنشئ طلباً |
| موافقة المسؤول تظهر فوراً للزبون | زر "موافقة" في لوحة المسؤول ⇒ الحالة تتغير في صفحة الزبون |
| الصلاحيات | أزرار "اختبار الصلاحيات" في صفحة الزبون: طلب زبون آخر وقناة المسؤول ⇒ مرفوض |
| RabbitMQ نفسه | http://localhost:15672 (ecommerce / ecommerce_pw) ⇒ Queues |

## ملفات المتطلب الرابع
```
src/main/java/ecommerce/messaging/OrderEvent.java            شكل الحدث
src/main/java/ecommerce/messaging/OutboxEvent(.Repository)   جدول الـ outbox
src/main/java/ecommerce/messaging/OrderEventPublisher.java   يكتب الحدث في نفس معاملة الطلب
src/main/java/ecommerce/messaging/OutboxRelay.java           ينشر من الـ outbox إلى RabbitMQ (confirms)
src/main/java/ecommerce/messaging/MessagingConfig.java       الـ exchange والطوابير (main / retry / dlq / realtime)
src/main/java/ecommerce/realtime/WebSocketConfig.java        /ws + STOMP
src/main/java/ecommerce/realtime/StompAuthInterceptor.java   الهوية والصلاحيات قبل الاشتراك
src/main/java/ecommerce/realtime/OrderBroadcaster.java       البث للقناتين
src/main/java/ecommerce/realtime/RealtimeEventListener.java  RabbitMQ ⇒ WebSocket
src/main/resources/static/realtime/*                         صفحتا الزبون والمسؤول
email-worker/                                                العامل المستقل (Node.js)
async/*.sh                                                   سكربتات الإثبات
.env.example                                                 إعداد خدمة بريد خارجية
```
تعديلات صغيرة: `OrderService` (استدعاء الأحداث)، `User`/`UserDtos`/`AuthController` (حقل `email`)، `UserDirectory` (`contact`)،
`SecurityConfig` (السماح بـ `/ws` و `/realtime/**`)، `pom.xml` (amqp + websocket)، `application.properties`، `docker-compose.yml`.

---

# المتطلب الخامس: التوسع وتوزيع الأحمال (Scalability & Load Distribution)

## الصورة الكاملة
```
                          ┌──▶ app1 ─┐
 العميل ── :8080 ──▶ Nginx ┼──▶ app2 ─┼──▶ PostgreSQL (primary + replica) | Redis | RabbitMQ | warehouse (gRPC)
            (least_conn)  └──▶ app3 ─┘                                              │
                                                              email.order-created ──┼──▶ email-worker-1
                                                                                    ├──▶ email-worker-2
                                                                                    └──▶ email-worker-3
```
- **3 نسخ من التطبيق** (`app1`، `app2`، `app3`) من نفس الصورة، بلا منافذ خارجية. كل الطلبات تمر عبر **Nginx** على المنفذ 8080،
  فكل الروابط والسكربتات السابقة تعمل كما هي.
- **3 عمّال بريد** (`deploy.replicas: 3`) يستهلكون نفس الطابور. RabbitMQ يوزع الرسائل بينهم (competing consumers).
- كل رد يحمل الترويسة `X-Instance` (اسم النسخة) و `X-Upstream` (عنوانها)، و `GET /api/v1/instance` يعرض النسخة وعنوان العميل كما تراه.

## استراتيجية التوزيع: `least_conn` (ولماذا)
| الاستراتيجية | لماذا لا / لماذا نعم |
|---|---|
| round-robin (الافتراضي) | يوزع بالدور بغض النظر عن انشغال النسخة. طلباتنا غير متساوية (منتج من Redis ≈ 5ms، إنشاء طلب مع DB و gRPC و outbox ≈ 50ms)، فقد تتكدس الثقيلة على نسخة واحدة |
| ip_hash / sticky | **غير مطلوب**: التطبيق stateless (JWT، وكل الحالة في PostgreSQL/Redis/RabbitMQ). وكان سيرسل كل طلبات عميل واحد (أو k6 كله) إلى نسخة واحدة |
| **least_conn** ✅ | الطلب الجديد يذهب للنسخة التي عندها **أقل طلبات جارية**، فالنسخة المشغولة تأخذ أقل تلقائياً. ويوزع اتصالات WebSocket الطويلة بالتساوي |

ومعها في `nginx/nginx.conf`:
- **فحص صحة سلبي:** `max_fails=2 fail_timeout=10s`، يعني فشلان خلال 10 ثوانٍ يستبعدان النسخة.
- **إعادة توجيه عند الفشل:** `proxy_next_upstream error timeout http_502/503/504`. الطلب يُعاد على نسخة أخرى إن فشل الاتصال،
  و POST لا يُعاد إن كان قد وصل للنسخة فعلاً (لا طلب شراء مكرر).
- **`resolve` + `resolver 127.0.0.11`:** يعيد سؤال DNS كل 5 ثوانٍ (انظر المشكلة 7).
- **WebSocket:** ترقية الاتصال (Upgrade) و `proxy_read_timeout 1h` (انظر المشكلة 6).

## المشاكل الخفية: ما يُحفظ محلياً داخل النسخة
بحثنا في كل الكود عن أي حالة تعيش في ذاكرة أو قرص أو تزامن نسخة واحدة:

| # | المشكلة (قبل) | العرَض مع 3 نسخ | الإصلاح (بعد) | أين |
|---|---|---|---|---|
| 1 | عدّاد محاولات الدخول الفاشلة في `ConcurrentHashMap` داخل كل نسخة | المحاولات تتوزع، فكل نسخة ترى ثلثها: **15 محاولة بدل 5** (اختبرناه: 15 قبل، 5 بعد) | العدّاد في **Redis**: `INCR login:fail:{user}\|{ip}` + `EXPIRE` | `LoginAttemptService` |
| 2 | صور المنتجات على قرص النسخة (`/app/data`) | الصورة المرفوعة على app1 تعطي **404** من app2 و app3 | **volume واحد مشترك** للنسخ الثلاث (وفي عدة أجهزة: تخزين كائنات مثل S3/MinIO) | `docker-compose.yml` |
| 3 | `request.getRemoteAddr()` خلف Nginx = **IP الـ Nginx** | كل الزوار "عميل واحد": حظر الدخول (المفتاح user+IP) يصيب المستخدم الحقيقي من كل مكان، ولا يمكن تمييز المهاجم | Nginx يضع `X-Forwarded-For $remote_addr` (استبدال لا إضافة: لا يمكن تزويره)، و `server.forward-headers-strategy=native` | `nginx.conf` + `application.properties` |
| 4 | الإيقاف الفوري (`server.shutdown=immediate` في Spring Boot 3.2) | `docker stop` قد يقطع طلباً جارياً، فيُنفَّذ طلب شراء ويضيع رده (لم يظهر في تجاربنا لأن Nginx يعيد المحاولة، انظر النتائج) | `server.shutdown=graceful`: تكمل الطلبات الجارية ثم تغلق، و Nginx يحوّل الجديد لغيرها | `application.properties` |
| 5 | المهام المجدولة تعمل في **كل** نسخة: `ReleaseRetryJob` كانت تقرأ نفس الإرجاعات المعلقة في النسخ الثلاث | نفس الإرجاع يُرسل للمستودع 3 مرات، وحذف متسابق | كل نسخة تحجز صفوفها بـ `FOR UPDATE SKIP LOCKED` (و `OutboxRelay` مصمم هكذا من المتطلب الرابع) | `ReleaseRetryJob` |
| 6 | WebSocket عبر Nginx: بدون ترويسات Upgrade يفشل الاتصال، ومهلة Nginx الافتراضية 60 ثانية | التحديثات اللحظية لا تعمل، أو تنقطع كل دقيقة | `Upgrade`/`Connection` + `proxy_read_timeout 1h`. والبث بين النسخ عبر طابور RabbitMQ لكل نسخة (من المتطلب الرابع)، والصفحات تعيد الاتصال تلقائياً إن سقطت نسختها | `nginx.conf` |
| 7 | Nginx يحفظ IP النسخ عند الإقلاع فقط | نسخة أُعيد إنشاؤها بـ IP جديد تبقى "ميتة" عند Nginx | `server appN:8080 resolve` + `resolver 127.0.0.11 valid=5s` | `nginx.conf` |
| 8 | سباق الإقلاع: 3 نسخ تقلع معاً على قاعدة جديدة | `AdminInitializer`: كلها ترى "لا يوجد admin" وتنشئه ⇒ unique violation ⇒ **النسخة تسقط**. و `CREATE INDEX` المتزامن قد يفشل. و Hibernate `ddl-auto` ينشئ الجداول من 3 نسخ معاً | التقاط التعارض في `AdminInitializer`، و `pg_advisory_lock` حول الفهارس، و app2/app3 تنتظر app1 حتى تصبح healthy | `AdminInitializer`، `PerformanceIndexes`، `docker-compose.yml` |
| 9 | عامل البريد: "هل أُرسل؟ ⇒ أرسل ⇒ سجّل" ليست عملية ذرية | حدث مكرر (النشر "مرة على الأقل") يصل لعاملين في نفس اللحظة ⇒ **بريدان** | كل عامل يحجز الحدث بـ `SET email:sent:{id} NX EX 60` (ذري في Redis). النسخة الأخرى تؤجَّل 5 ثوانٍ ثم تُعرف كمرسلة (اختبرناه) | `email-worker/worker.js` |

**ما فحصناه ولم يكن مشكلة** (لأنه صُمم مشتركاً من البداية):
- **JWT:** نفس `JWT_SECRET` لكل النسخ، فالتوكن من app1 صالح في app3.
- **كاش المنتجات و read-your-writes:** في Redis (المتطلب الثالث).
- **ETag:** بصمة الجسم، فهي متطابقة في كل النسخ.
- **أحداث الطلبات:** outbox في PostgreSQL + `SKIP LOCKED`.
- **الاتصالات بقاعدة البيانات:** 3 نسخ × (10 primary + 10 replica) = 60 اتصالاً، أقل من حد PostgreSQL الافتراضي 100.

## التشغيل والإثباتات (Git Bash، من مجلد ecommerce-v2)
```bash
docker compose up -d --build          # app1 أولاً، ثم app2/app3، ثم Nginx
docker compose ps                     # app1 app2 app3 (healthy) + nginx + email-worker-1..3

bash scale/distribution-test.sh       # 500 طلب، 50 مستخدماً متزامناً ⇒ جدول التوزيع على النسخ
bash scale/failover-test.sh           # ضغط متواصل + إيقاف app2 ثم إعادتها ⇒ 0 طلبات فاشلة
bash scale/failover-test.sh kill      # نفس الشيء مع إيقاف مفاجئ (كأن النسخة انهارت)
bash scale/workers-test.sh            # 30 طلباً ⇒ توزيع الرسائل على العمّال الثلاثة، بلا تكرار

# المشاكل الخفية قبل الإصلاح وبعده (نفس الكود، والملف يعيد السلوك القديم):
docker compose -f docker-compose.yml -f docker-compose.scale-before.yml up -d
bash scale/problems-test.sh           # قبل: ✘ لا حظر بعد 10 محاولات، ✘ الصورة 404 من نسختين، ✘ IP الـ Nginx
bash scale/failover-test.sh           # قبل: shutdown=immediate (انظر الملاحظة في النتائج)
docker compose up -d
bash scale/problems-test.sh           # بعد: ✔ ✔ ✔
```
النتائج تُحفظ أيضاً في `perf/results/scale-distribution.md` و `scale-failover.md`.
سكربتا الضغط يوجّهان العمّال مؤقتاً إلى Mailpit (مئات الطلبات = مئات الرسائل)، ثم يعيدانهم لإعدادات `.env`.

| الإثبات المطلوب | كيف |
|---|---|
| توزيع الطلبات على النسخ تحت ضغط (500 طلب) | `distribution-test.sh`: عدد الطلبات ونسبتها و p50/p95 لكل نسخة |
| استمرار النظام عند إيقاف نسخة | `failover-test.sh`: الطلبات قبل الإيقاف وأثناءه وبعده لكل نسخة، وعدد الفاشل |
| العمّال يتقاسمون الطابور | `workers-test.sh`: عدد الرسائل لكل عامل، والمجموع = عدد الطلبات بالضبط |
| كل مشكلة قبل الإصلاح وبعده | `problems-test.sh` على `docker-compose.scale-before.yml` ثم على الوضع العادي، والجدول أعلاه |

## النتائج الفعلية (Docker Desktop على Windows، 3 نسخ)

**1) توزيع 500 طلب (50 مستخدماً متزامناً، `least_conn`):**

| النسخة | الطلبات | النسبة |
|---|---|---|
| app1 | 175 | 35.0% |
| app2 | 166 | 33.2% |
| app3 | 159 | 31.8% |
| **المجموع** | **500** | أخطاء: **0** |

**2) الاستمرارية عند إيقاف app2 (قراءة 25 مستخدماً + إنشاء طلبين/ثانية، 75 ثانية):**

| المرحلة | app1 | app2 | app3 |
|---|---|---|---|
| A: قبل الإيقاف | 1163 | 1170 | 1117 |
| B: أثناء الإيقاف | 2119 | 332 (حتى لحظة الإيقاف) | 2095 |
| C: بعد إعادة app2 | 4530 | 164 | 4507 |

المجموع 17202 طلباً، **0 أخطاء قراءة، 0 طلبات شراء فاشلة**. Nginx أخرج app2 من التوزيع ثم أعادها لما رجعت.
(قلة طلبات app2 في المرحلة C سببها `least_conn`: النسخة الراجعة لسا عم تسخن، فردودها أبطأ وبتاخد أقل.)

**3) العمّال الثلاثة يتقاسمون الطابور (30 طلباً):** 10 / 10 / 10، و30 بريداً مختلفاً، بلا أي تكرار.
وتجربة إرسال نفس الحدث لعاملين معاً: بريد واحد فقط (الحجز الذري `SET NX`).

**4) المشاكل الخفية قبل وبعد (`problems-test.sh`، بعد ما تصير النسخ الثلاث healthy):**

| المشكلة | قبل (`scale-before.yml`) | بعد |
|---|---|---|
| عدّاد الدخول | 10 محاولات خاطئة كلها 401، **بلا أي حظر** | 401 ×5 ثم **429** من المحاولة السادسة |
| صورة المنتج | رُفعت على app3: app1=404 app2=404 app3=200 (**3/9**) | رُفعت على app2: **9/9 = 200** من النسخ الثلاث |
| IP العميل | النسخة ترى `172.19.0.14` = **IP الـ Nginx** | النسخة ترى `172.19.0.1` = **IP العميل الحقيقي** |
| النتيجة | **0 سليم / 3 مشكلة** | **3 سليم / 0 مشكلة** |

**5) إيقاف العمّال ثم تشغيلهم مع Mailtrap (`worker-stop-test.sh`):**
3 طلبات أثناء التوقف ⇒ 3 رسائل انتظرت في `email.order-created` ⇒ بعد التشغيل وصل بريد الثلاثة.
Mailtrap المجاني رفض 6 محاولات بـ `550 Too many emails per second`، فأعاد العمّال المحاولة كل 5 ثوانٍ
(وأحياناً عامل غير الأول هو اللي نجح)، فنجحت الرسائل بالمحاولات 1 و 3 و 5. هذا فشل حقيقي من خدمة خارجية،
والنظام تعافى منه وحده. ولو فشلت المحاولة الخامسة كانت الرسالة ستذهب إلى DLQ وتُعاد بـ `replay-dlq.js`، ولا تضيع.

**ملاحظة صريحة عن الإيقاف اللطيف (المشكلة 4):** شغّلنا `failover-test.sh` بالوضعين، و**لم يظهر أي طلب فاشل**
حتى مع `shutdown=immediate`، لأن `proxy_next_upstream` في Nginx يعيد إرسال الطلب لنسخة أخرى إذا انقطع الاتصال.
الخطر الحقيقي بدون graceful هو طلب شراء **قيد التنفيذ** لحظة الإيقاف (يُنفَّذ ويضيع رده، وإعادة POST قد لا تحصل).
هذه نافذة زمنية صغيرة جداً ولم تقع في تجاربنا. لذلك نعتبر graceful احتياطاً صحيحاً، وليس شيئاً أثبتناه بالأرقام.

## ملفات المتطلب الخامس
```
nginx/nginx.conf                                   موزع الحمل (least_conn، resolve، WebSocket، إعادة المحاولة)
docker-compose.yml                                 app1/app2/app3 + nginx + email-worker ×3 (YAML anchors)
docker-compose.scale-before.yml                    يعيد المشاكل الخفية لإثباتها
src/main/java/ecommerce/config/InstanceInfo.java   X-Instance + GET /api/v1/instance
src/main/java/ecommerce/security/LoginAttemptService.java   العدّاد في Redis
src/main/java/ecommerce/inventory/ReleaseRetryJob.java      SKIP LOCKED
src/main/java/ecommerce/config/AdminInitializer.java        سباق إنشاء المسؤول
src/main/java/ecommerce/config/db/PerformanceIndexes.java   advisory lock
email-worker/worker.js                             حجز ذري للحدث بين العمّال
perf/k6/scale.js, perf/k6/failover.js              اختبارات الضغط
scale/*.sh                                         سكربتات الإثبات
```

---

# المتطلب السادس: المراقبة وتتبّع الأعطال (Monitoring & Observability)

الهدف: نعرف ما يحدث داخل النظام، ونعلم بالمشكلة **قبل** أن يخبرنا بها المستخدم.

## الصورة الكاملة
```
           ┌──────────── المقاييس (pull كل 5 ثوانٍ) ─────────────┐
           │                                                     ▼
 app1/app2/app3 (/actuator/prometheus)                     Prometheus ──قواعد التنبيه──▶ Alertmanager ──بريد──▶ Mailpit
 email-worker ×3 (:9100/metrics)                               │                                      (localhost:18025)
 RabbitMQ (:15692/metrics/per-object)                          ▼
                                                            Grafana (localhost:3000)

 السجلات: كل خدمة تكتب JSON على stdout => docker compose logs. كل سطر يحمل correlationId:
 Nginx ──X-Correlation-Id──▶ نسخة التطبيق ──gRPC metadata──▶ المستودع (PHP)
                                  └──outbox + خاصية correlationId في رسالة RabbitMQ──▶ البث اللحظي (النسخ الثلاث) + عامل البريد
```

| الأداة | الرابط | ملاحظة |
|---|---|---|
| Grafana | http://localhost:3000 | اللوحة تفتح مباشرة بدون دخول (للتعديل: admin / admin) |
| Prometheus | http://localhost:19090 | Status ← Targets (هل يقرأ من الكل؟)، Alerts (حالة التنبيهات) |
| Alertmanager | http://localhost:19093 | التنبيهات الحالية |
| Mailpit | http://localhost:18025 | بريد التنبيهات FIRING / RESOLVED |

## 1) المقاييس: Prometheus
| المقياس | من أين | يجيب عن |
|---|---|---|
| `http_server_requests_seconds_count{instance,uri,status}` | Spring Boot Actuator + Micrometer (تلقائي) | **عدد الطلبات لكل نسخة**، و**الأخطاء** (status 4xx/5xx) |
| `http_server_requests_seconds_bucket` (histogram) | نفسه، مع `percentiles-histogram=true` | **زمن الاستجابة** p50 / p95 لكل نسخة ولكل مسار |
| `rabbitmq_queue_messages_ready{queue}` | إضافة `rabbitmq_prometheus` (مفعّلة بـ `monitoring/rabbitmq/enabled_plugins`) | **حجم الطابور**: email.order-created و retry و dlq |
| `ecommerce_outbox_pending` | `AppMetrics` (عدد صفوف outbox غير المنشورة) | الأحداث التي لم تصل RabbitMQ بعد (يكبر لو توقف RabbitMQ) |
| `ecommerce_orders_created_total` | `AppMetrics` | الطلبات المنشأة لكل نسخة |
| `ecommerce_grpc_client_seconds{method,status}` | `GrpcObservabilityInterceptor` | نداءات خدمة المستودع: زمنها وكم فشل منها |
| `email_worker_messages_total{worker,result}` | `email-worker/observability.js` | sent / failed / dlq / duplicate لكل عامل |
| `up{job,instance}` | Prometheus نفسه | هل الخدمة حيّة؟ (0 = لا يصل إليها) |

**لماذا يقرأ Prometheus من كل نسخة مباشرة وليس عبر Nginx؟** عبر Nginx سيصل كل مرة لنسخة مختلفة، فلا نعرف أرقام كل نسخة، ولا نعرف أي نسخة توقفت.
النسخ تُعرف من شبكة Docker بأسمائها (app1, app2, app3)، والعمّال الثلاثة بـ DNS الخاص بـ Docker (`dns_sd_configs`) لأنها نسخ من خدمة واحدة.

**الأمان:** `/actuator` لا يُفتح للخارج: Nginx يرد 404 على `/actuator`، وPrometheus يصل إليه فقط داخل شبكة Docker. ولا نكشف غير `health` و`prometheus`.

## 2) اللوحة: Grafana
تُنشأ تلقائياً عند التشغيل (provisioning: `monitoring/grafana/`). تتحدث كل 5 ثوانٍ:
- **نظرة سريعة:** النسخ العاملة (من 3)، العمّال العاملون، طلبات/ثانية، نسبة أخطاء 5xx، زمن p95، حجم طابور البريد، الـ DLQ، التنبيهات النشطة.
- **لكل نسخة:** طلبات/ثانية، زمن الاستجابة p50/p95، الأخطاء 4xx و 5xx، أبطأ المسارات.
- **الطوابير:** حجم كل طابور + outbox، الرسائل لكل عامل، الطلبات المنشأة لكل نسخة، نداءات gRPC للمستودع.
- **التنبيهات والموارد:** جدول التنبيهات، ذاكرة JVM لكل نسخة.

## 3) التنبيهات (`monitoring/prometheus/alerts.yml`)
| التنبيه | الشرط | لمدة | كيف نجربه |
|---|---|---|---|
| **AppInstanceDown** | `up{job="ecommerce-app"} == 0` | 15s | `docker compose stop app2` |
| **EmailWorkersDown** | أقل من 3 عمّال يرد | 15s | `docker compose stop email-worker` |
| **RabbitMQDown** | `up{job="rabbitmq"} == 0` | 15s | `docker compose stop rabbitmq` |
| **EmailQueueBacklog** (امتلاء الطابور) | أكثر من 10 رسائل تنتظر | 20s | إيقاف العمّال + طلبات |
| **DeadLetterQueueNotEmpty** | رسالة في الـ DLQ | 10s | `async/dlq-test.sh` |
| **OutboxBacklog** | أكثر من 20 حدثاً لم يُنشر | 30s | إيقاف RabbitMQ + طلبات |
| **HighErrorRate** (ارتفاع الأخطاء) | أكثر من 5% من الطلبات 5xx خلال دقيقة | 20s | إيقاف المستودع + طلبات شراء (ترد 503) |
| **InventoryServiceErrors** | أي نداء gRPC فاشل للمستودع | 10s | `docker compose stop warehouse` |
| **HighLatencyP95** | p95 أكثر من ثانية | 1m | ضغط شديد |

`for` يمنع الإنذار الكاذب: الشرط يجب أن يستمر هذه المدة (التنبيه يكون PENDING ثم FIRING).
Alertmanager يرسل بريداً عند البدء (FIRING) وعند الحل (RESOLVED)، ويجمع التنبيهات المتشابهة في بريد واحد (`group_by`).

## 4) السجلات JSON + معرّف التتبّع (Correlation ID)
كل الخدمات الأربع تكتب **نفس الحقول**، سطر = كائن JSON:
```json
{"ts":"2026-11-30T10:35:56.719Z","level":"INFO","service":"ecommerce-app","instance":"app2","correlationId":"trace-1764499000-123","msg":"Order #77 created: 1 item(s), total 19.99, reservation ...","logger":"ecommerce.order.OrderService","thread":"http-nio-8080-exec-3","user":"reem"}
```
| الخدمة | كيف تكتب JSON | من أين تعرف المعرّف |
|---|---|---|
| Nginx | `log_format json` | يأخذ `X-Correlation-Id` من العميل إن كان آمناً، وإلا ينشئه (`$request_id`)، ويرسله للنسخة |
| التطبيق (Java) | `JsonLogLayout` + `logback-spring.xml` | `CorrelationIdFilter` يضعه في MDC (فيظهر في كل سطر) ويعيده في ترويسة الرد |
| المستودع (PHP) | `App\Support\JsonLog` | من gRPC metadata `x-correlation-id` (يضعه `GrpcObservabilityInterceptor`) |
| عامل البريد (Node) | `observability.js` | من خاصية `correlationId` في رسالة RabbitMQ |

**المعرّف عبر RabbitMQ:** الطلب يُحفظ مع الحدث في outbox (المتطلب الرابع)، فنحفظ معه `correlation_id`. `OutboxRelay` يضعه في الرسالة،
والعامل يحافظ عليه حتى عند إعادة المحاولة (retry) والـ DLQ. فبريد أُرسل بعد 5 محاولات ما زال مربوطاً بطلب HTTP الأصلي.

## 5) حماية البيانات
1. **لا نسجّل ما فيه أسرار أصلاً:** سطر الطلب = الطريقة + **المسار فقط** (بلا query string، بلا ترويسات، بلا جسم الطلب). في Nginx `$uri` وليس `$request_uri`.
2. **مسح تلقائي (خط دفاع ثانٍ):** كل سطر يمر على `SecretMasker` (بنفس القواعد في Java و PHP و Node): JWT، `Bearer ...`، `password=` / `"password":"..."` / `token` / `secret`، وكلمات المرور داخل الروابط `amqp://user:pass@` => `[REDACTED]`.
3. **في السجل اسم المستخدم فقط** (`user`)، وليس التوكن. وبريد الزبون في سجل العامل مخفي جزئياً: `r***@example.com`.
4. معرّف التتبّع القادم من الخارج يُقبل فقط إن كان `[A-Za-z0-9._-]{8,64}` (لا حقن أسطر في السجلات).

## التشغيل والإثباتات (Git Bash، من مجلد ecommerce-v2)
```bash
docker compose up -d --build             # أول مرة بعد التعديل (التطبيق + العامل + المستودع تغيّروا)
bash observe/check.sh                    # هل Prometheus/Grafana/Alertmanager شغالة؟ وهل يقرأ من كل الخدمات؟

# 1) اللوحة أثناء ضغط على النظام (افتح http://localhost:3000 قبلها)
bash observe/load-test.sh                # 3 دقائق: تصفح + شراء + أخطاء 404/401
bash observe/load-test.sh stop           # نفسه + إيقاف app2 في المنتصف (تراه في اللوحة + تنبيه)

# 2) تنبيه عند إيقاف خدمة (ويصل بريداً إلى Mailpit)
bash observe/alert-test.sh               # إيقاف app2  => AppInstanceDown => FIRING ثم RESOLVED
bash observe/alert-test.sh queue         # امتلاء الطابور
bash observe/alert-test.sh errors        # ارتفاع الأخطاء
bash observe/alert-test.sh all

# 3) تتبّع رحلة طلب واحد من بدايته لنهايته
bash observe/trace-test.sh               # كل سطور السجل لطلب واحد من nginx والتطبيق والمستودع والعامل

# 4) لا كلمات مرور ولا توكنات في السجلات
bash observe/secrets-test.sh

# يدوياً: كل ما حدث لطلب معيّن
docker compose logs | grep <correlationId>
```
السكربتات التي تنشئ طلبات كثيرة توجّه العمّال مؤقتاً إلى Mailpit (حصة Mailtrap المجانية صغيرة)، ثم تعيدهم لإعدادات `.env`.

## النتائج الفعلية (Docker Desktop على Windows)

**الفحص `observe/check.sh`:** 9 سليم / 0 مشكلة. Prometheus يقرأ من app1 و app2 و app3، والعمّال الثلاثة، وRabbitMQ.

**1) اللوحة أثناء ضغط (`load-test.sh stop`، 3 دقائق، وإيقاف app2 في المنتصف):**

| المقياس | القيمة |
|---|---:|
| كل الطلبات | 16882 |
| طلبات/ثانية | 91.4 |
| p95 | 49 ms |
| طلبات شراء ناجحة | 541 |
| طلبات شراء فشلت | **0** |
| أخطاء خادم 5xx | **0** (حتى أثناء توقف app2) |

بعد إيقاف app2: `AppInstanceDown` صار **pending بعد 7s** و**firing بعد 19s** (شرط `for: 15s`).

**2) التنبيهات (`alert-test.sh all`): 9 نجح / 0 فشل**

| السيناريو | التنبيه | pending | firing | البريد | الحل بعد إعادة الخدمة |
|---|---|---:|---:|---|---:|
| إيقاف app2 | AppInstanceDown | 10s | 23s | `[FIRING:1] AppInstanceDown app2` | 25s + `[RESOLVED]` |
| إيقاف العمّال + 15 طلباً | EmailWorkersDown | 5s | 18s | | |
| | EmailQueueBacklog (امتلاء الطابور) | 1s | 9s | `[FIRING:1] EmailQueueBacklog` | 11s |
| إيقاف المستودع + طلبات شراء | InventoryServiceErrors | 16s | 24s | | |
| | HighErrorRate (ارتفاع الأخطاء) | 1s | 9s | `[FIRING:1] HighErrorRate` | 56s |

`HighErrorRate` احتاج 56 ثانية ليُحل لأنه يحسب النسبة على **آخر دقيقة** (`rate[1m]`): الأخطاء القديمة تبقى في الحساب حتى تخرج من النافذة.
وأثناء توقف app2 كان الموقع يرد 200 عبر app1/app3.

**3) تتبّع رحلة طلب (`trace-test.sh`):** 10 سطور بمعرّف واحد، من 4 خدمات و 3 نسخ:
```
09:25:16.226  warehouse              gRPC ReserveStock -> RESERVED (12 ms)
09:25:16.228  ecommerce-app/app2     gRPC ReserveStock -> OK (18 ms)
09:25:16.246  ecommerce-app/app2     Order #601627 created: 1 item(s), total 19.99, reservation 9d2ba800-...
09:25:16.253  ecommerce-app/app2     HTTP POST /api/v1/orders -> 201 (72 ms)
09:25:16.253  nginx                  POST /api/v1/orders -> 201 via 172.19.0.16:8080 (0.076s)
09:25:16.265  ecommerce-app/app1     WebSocket broadcast ORDER_CREATED for order #601627
09:25:16.265  ecommerce-app/app3     WebSocket broadcast ORDER_CREATED for order #601627
09:25:16.277  ecommerce-app/app1     Published order.created event 5ebe562e-... to RabbitMQ
09:25:16.279  ecommerce-app/app2     WebSocket broadcast ORDER_CREATED for order #601627
09:25:16.383  email-worker           SENT order #601627 (event 5ebe562e) attempt 1/5 -> c***@example.com
```
- الطلب خدمته app2، لكن الحدث نشرته app1: كل النسخ تقرأ جدول outbox (`SKIP LOCKED`) ومعرّف التتبّع محفوظ مع الحدث، فلم يضع.
- Nginx يكتب سطره بعد انتهاء الرد، لذلك يظهر بعد سطور التطبيق.
- سطر المستودع: RoadRunner (مشغّل PHP) يغلّف ما يكتبه العامل داخل سطر JSON خاص به؛ السكربت يستخرج سطرنا الداخلي.

**4) الأسرار (`secrets-test.sh`): PASS.** بحثنا في سجلات كل الخدمات عن 8 أسرار حقيقية (كلمة مرور المستخدم، كلمة خاطئة، توكن JWT، توقيعه،
كلمة مرور المسؤول، كلمة مرور القاعدة/RabbitMQ، سر توقيع JWT، كلمة مرور SMTP): **ولا واحد موجود.**
وطلب فيه `?token=...&password=...` سُجّل كـ `GET /api/v1/products` فقط.

**ما لم نضفه (وكيف نكمله):** السجلات تُجمع بـ `docker compose logs` والبحث بـ grep. في الإنتاج نضيف أداة تجميع سجلات (Loki أو ELK) فنبحث بالـ correlationId من Grafana نفسها، وكل شيء جاهز لذلك لأن السجلات JSON بحقول ثابتة.

## ملفات المتطلب السادس
```
monitoring/prometheus/prometheus.yml              من أين نجمع المقاييس (النسخ، العمّال، RabbitMQ)
monitoring/prometheus/alerts.yml                  قواعد التنبيه
monitoring/alertmanager/alertmanager.yml          إرسال التنبيهات بريداً
monitoring/grafana/                               مصدر البيانات + اللوحة (تُنشأ تلقائياً)
monitoring/rabbitmq/enabled_plugins               تفعيل مقاييس RabbitMQ
src/main/java/ecommerce/observability/
    CorrelationIdFilter.java                      المعرّف في MDC + سطر لكل طلب HTTP
    CorrelationId.java                            ثوابت + تشغيل كود بمعرّف معيّن (OutboxRelay، مستمع RabbitMQ)
    JsonLogLayout.java                            تنسيق JSON لكل سطر سجل
    SecretMasker.java                             مسح الأسرار
    GrpcObservabilityInterceptor.java             المعرّف في gRPC metadata + مقياس النداءات
    AppMetrics.java                               مقاييس خاصة (outbox، الطلبات)
src/main/resources/logback-spring.xml             تفعيل JSON
messaging/OutboxEvent.java, OutboxRelay.java      حفظ المعرّف مع الحدث ونقله لـ RabbitMQ
warehouse/app/Support/JsonLog.php, SecretMasker.php   سجل المستودع
email-worker/observability.js                     سجل العامل + مقاييسه
nginx/nginx.conf                                  سجل JSON + X-Correlation-Id + منع /actuator
perf/k6/observe.js, observe/*.sh                  الضغط وسكربتات الإثبات
```
