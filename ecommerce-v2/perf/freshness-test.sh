#!/bin/bash
# إثبات: الكاش يعمل (MISS ثم HIT)، و ETag يعطي 304، وتعديل المنتج يظهر فوراً للزائر رغم الكاش ونسخة القراءة.
# التشغيل (Git Bash، والمشروع شغّال بوضع "بعد"):  bash perf/freshness-test.sh
BASE=${BASE:-http://localhost:8080}
J='Content-Type: application/json'
PASS=0; FAIL=0
ok()   { echo "  PASS: $1"; PASS=$((PASS+1)); }
bad()  { echo "  FAIL: $1"; FAIL=$((FAIL+1)); }
hdr()  { grep -i "^$1:" | head -1 | cut -d' ' -f2- | tr -d '\r'; }
code() { head -1 | cut -d' ' -f2; }

ADMIN=$(curl -s -X POST $BASE/api/v1/auth/login -H "$J" -d '{"username":"admin","password":"Admin@12345"}' \
  | sed -n 's/.*"accessToken":"\([^"]*\)".*/\1/p')
[ -z "$ADMIN" ] && { echo "admin login failed"; exit 1; }

PID=$(curl -s -X POST $BASE/api/v1/products -H "$J" -H "Authorization: Bearer $ADMIN" \
  -d '{"name":"Fresh v1","price":10,"category":"fresh-test"}' | sed -n 's/.*"id":\([0-9]*\).*/\1/p')
echo "منتج الاختبار رقم $PID"

echo "1) الكاش: أول قراءة MISS والثانية HIT"
H1=$(curl -s -D - -o /dev/null $BASE/api/v1/products/$PID)
H2=$(curl -s -D - -o /dev/null $BASE/api/v1/products/$PID)
C2=$(echo "$H2" | hdr X-Cache)
# أول قراءة قد تكون HIT لأن الإنشاء يكتب في الكاش مباشرة (write-through) - المهم أن الثانية HIT
[ "$C2" = "HIT" ] && ok "X-Cache الثانية = HIT" || bad "X-Cache الثانية = '$C2'"

echo "2) ETag: نفس المنتج بدون تغيير => 304 بدون جسم"
ETAG=$(echo "$H2" | hdr ETag)
R=$(curl -s -D - -o /dev/null -w "SIZE:%{size_download}" -H "If-None-Match: $ETAG" $BASE/api/v1/products/$PID)
SZ=$(echo "$R" | sed -n 's/.*SIZE:\([0-9]*\).*/\1/p')
[ "$(echo "$R" | code)" = "304" ] && [ "$SZ" = "0" ] && ok "304 Not Modified، حجم الجسم = 0 بايت (ETag=$ETAG)" \
  || bad "المتوقع 304، الفعلي $(echo "$R" | code) وحجم $SZ"

echo "3) المسؤول يعدّل المنتج، والزائر (بدون توكن) يقرأ مباشرة بعده"
curl -s -o /dev/null -X PUT $BASE/api/v1/products/$PID -H "$J" -H "Authorization: Bearer $ADMIN" \
  -d '{"name":"Fresh v2","price":12.5,"category":"fresh-test"}'
BODY=$(curl -s $BASE/api/v1/products/$PID)
echo "$BODY" | grep -q '"name":"Fresh v2"' && echo "$BODY" | grep -q '"price":12.5' \
  && ok "التفاصيل تعرض الاسم والسعر الجديدين فوراً" || bad "التفاصيل ما زالت قديمة: $BODY"
LIST=$(curl -s "$BASE/api/v1/products?category=fresh-test&size=100")
echo "$LIST" | grep -q '"name":"Fresh v2"' && ! echo "$LIST" | grep -q '"name":"Fresh v1"' \
  && ok "القائمة تعرض الاسم الجديد فوراً" || bad "القائمة ما زالت قديمة"

echo "4) بعد التعديل: الـ ETag القديم لم يعد صالحاً => 200 بالبيانات الجديدة"
R=$(curl -s -D - -o /dev/null -H "If-None-Match: $ETAG" $BASE/api/v1/products/$PID)
[ "$(echo "$R" | code)" = "200" ] && ok "ETag القديم => 200 (ETag جديد: $(echo "$R" | hdr ETag))" \
  || bad "المتوقع 200، الفعلي $(echo "$R" | code)"

echo "5) تغيّر الكمية في المستودع يغيّر الـ ETag أيضاً (الكمية غير مخزّنة في الكاش)"
E1=$(curl -s -D - -o /dev/null $BASE/api/v1/products/$PID | hdr ETag)
curl -s -o /dev/null -X PUT $BASE/api/v1/products/$PID/stock -H "$J" -H "Authorization: Bearer $ADMIN" -d '{"quantity":7}'
B=$(curl -s -D /tmp/h_$$ $BASE/api/v1/products/$PID); E2=$(hdr ETag < /tmp/h_$$)
echo "$B" | grep -q '"availableQuantity":7' && [ "$E1" != "$E2" ] && ok "الكمية 7 تظهر فوراً و ETag تغيّر" \
  || bad "الكمية/ETag: $B"

echo "6) الحذف يظهر فوراً (404) رغم أن المنتج كان في الكاش"
curl -s -o /dev/null -X DELETE $BASE/api/v1/products/$PID -H "Authorization: Bearer $ADMIN"
C=$(curl -s -o /dev/null -w "%{http_code}" $BASE/api/v1/products/$PID)
[ "$C" = "404" ] && ok "GET بعد الحذف = 404" || bad "GET بعد الحذف = $C"

rm -f /tmp/h_$$
echo; echo "النتيجة: $PASS PASS / $FAIL FAIL"
[ "$FAIL" = "0" ]
