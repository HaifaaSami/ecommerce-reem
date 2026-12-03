#!/bin/bash
# إثبات نسخة القراءة: تعمل كنسخة حيّة للقراءة فقط، والمستخدم يرى ما أنشأه للتو.
# التشغيل (Git Bash، والمشروع شغّال بوضع "بعد"):  bash perf/replica-check.sh
BASE=${BASE:-http://localhost:8080}
J='Content-Type: application/json'
tok() { sed -n 's/.*"accessToken":"\([^"]*\)".*/\1/p'; }
PSQL_P="docker compose exec -T db psql -U ecommerce -d ecommerce -Atc"
PSQL_R="docker compose exec -T db-replica psql -U ecommerce -d ecommerce -Atc"

echo "1) هل db-replica نسخة احتياطية في وضع القراءة؟ (t = نعم)"
$PSQL_R "select pg_is_in_recovery()"

echo "2) حالة الـ replication على الأساسية (العميل، الحالة، التأخير):"
$PSQL_P "select client_addr, state, coalesce(replay_lag::text,'0') from pg_stat_replication"

echo "3) النسخة ترفض الكتابة:"
$PSQL_R "insert into products(name, price) values ('x', 1)" 2>&1 | tail -1

echo "4) نفس عدد الطلبات في الاثنتين:"
echo "   primary: $($PSQL_P 'select count(*) from orders')   replica: $($PSQL_R 'select count(*) from orders')"

echo "5) read-your-writes: زبون ينشئ طلباً ثم يقرؤه فوراً"
ADMIN=$(curl -s -X POST $BASE/api/v1/auth/login -H "$J" -d '{"username":"admin","password":"Admin@12345"}' | tok)
PID=$(curl -s -X POST $BASE/api/v1/products -H "$J" -H "Authorization: Bearer $ADMIN" \
  -d '{"name":"RYW item","price":3,"category":"ryw"}' | sed -n 's/.*"id":\([0-9]*\).*/\1/p')
curl -s -o /dev/null -X PUT $BASE/api/v1/products/$PID/stock -H "$J" -H "Authorization: Bearer $ADMIN" -d '{"quantity":100}'
U="ryw$RANDOM"
curl -s -o /dev/null -X POST $BASE/api/v1/auth/register -H "$J" -d "{\"username\":\"$U\",\"password\":\"password123\"}"
T=$(curl -s -X POST $BASE/api/v1/auth/login -H "$J" -d "{\"username\":\"$U\",\"password\":\"password123\"}" | tok)
OK=0
for i in 1 2 3 4 5; do
  OID=$(curl -s -X POST $BASE/api/v1/orders -H "$J" -H "Authorization: Bearer $T" \
    -d "{\"items\":[{\"productId\":$PID,\"quantity\":1}]}" | sed -n 's/^{"id":\([0-9]*\).*/\1/p')
  R=$(curl -s -D - -o /dev/null -H "Authorization: Bearer $T" $BASE/api/v1/orders/$OID)
  MY=$(curl -s -H "Authorization: Bearer $T" "$BASE/api/v1/orders/my?size=50")
  C=$(echo "$R" | head -1 | cut -d' ' -f2)
  FROM=$(echo "$R" | grep -i '^X-Read-From:' | cut -d' ' -f2- | tr -d '\r')
  echo "$MY" | grep -q "\"id\":$OID," && IN=yes || IN=no
  echo "   طلب #$OID: GET /orders/$OID => $C ، موجود في /orders/my: $IN ، قُرئ من: ${FROM:-?}"
  [ "$C" = "200" ] && [ "$IN" = "yes" ] && OK=$((OK+1))
done
[ "$OK" = "5" ] && echo "PASS: الزبون رأى كل طلب أنشأه فوراً" || { echo "FAIL ($OK/5)"; exit 1; }
echo
echo "لرؤية توجيه كل استعلام (PRIMARY / REPLICA) في السجل:"
echo "  LOG_DB_ROUTE=debug docker compose up -d app1 app2 app3 && docker compose logs -f app1 app2 app3 | grep 'db.route'"
