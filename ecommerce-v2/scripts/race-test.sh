#!/bin/bash
# إثبات الـ Race Condition: 10 طلبات متزامنة على آخر قطعة => ينجح طلب واحد فقط.
# التشغيل (من Git Bash، والمشروع شغّال):  bash scripts/race-test.sh
BASE=${BASE:-http://localhost:8080}
tok() { sed -n 's/.*"accessToken":"\([^"]*\)".*/\1/p'; }
J='Content-Type: application/json'

ADMIN=$(curl -s -X POST $BASE/api/v1/auth/login -H "$J" -d '{"username":"admin","password":"Admin@12345"}' | tok)
PID=$(curl -s -X POST $BASE/api/v1/products -H "$J" -H "Authorization: Bearer $ADMIN" \
  -d '{"name":"Last piece","price":10,"category":"race"}' | sed -n 's/.*"id":\([0-9]*\).*/\1/p')
echo "منتج رقم $PID"

# الكمية = 1 عبر واجهة المسؤول (تصل إلى خدمة المستودع بـ gRPC)
curl -s -o /dev/null -X PUT $BASE/api/v1/products/$PID/stock -H "$J" -H "Authorization: Bearer $ADMIN" -d '{"quantity":1}'

U="racer$RANDOM"
curl -s -X POST $BASE/api/v1/auth/register -H "$J" -d "{\"username\":\"$U\",\"password\":\"password123\"}" > /dev/null
T=$(curl -s -X POST $BASE/api/v1/auth/login -H "$J" -d "{\"username\":\"$U\",\"password\":\"password123\"}" | tok)

echo "إرسال 10 طلبات في نفس اللحظة..."
for i in $(seq 1 10); do
  curl -s -o /dev/null -w "%{http_code}\n" -X POST $BASE/api/v1/orders -H "$J" -H "Authorization: Bearer $T" \
    -d "{\"items\":[{\"productId\":$PID,\"quantity\":1}]}" >> /tmp/race_$$.txt &
done
wait
echo "النتائج:"; sort /tmp/race_$$.txt | uniq -c
OK=$(grep -c "^201$" /tmp/race_$$.txt); CONFLICT=$(grep -c "^409$" /tmp/race_$$.txt); rm -f /tmp/race_$$.txt
echo "المتوقع: 1 × 201 و 9 × 409"
docker compose exec -T warehouse php artisan stock:list
if [ "$OK" = "1" ] && [ "$CONFLICT" = "9" ]; then echo "PASS: نجح طلب واحد فقط"; else echo "FAIL: المتوقع 1×201 و 9×409 (الفعلي: ${OK}×201 و ${CONFLICT}×409)"; exit 1; fi
