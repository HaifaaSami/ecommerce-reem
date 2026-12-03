#!/bin/bash
# إثبات 4: حماية البيانات - لا كلمات مرور ولا توكنات في السجلات (كل الخدمات).
#   bash observe/secrets-test.sh
cd "$(dirname "$0")/.." && source observe/common.sh
wait_app
SINCE=$(date -u +%Y-%m-%dT%H:%M:%SZ)
CID="secrets-$(date +%s)-$RANDOM"
USER="sec$RANDOM$RANDOM"; PASS="S3cret-$RANDOM-Pass!"; WRONG="Wr0ng-$RANDOM-Pass!"
echo "1) نستعمل أسراراً حقيقية في طلبات عادية:"
curl -s -o /dev/null -X POST $BASE/api/v1/auth/register -H "$J" -d "{\"username\":\"$USER\",\"password\":\"$PASS\",\"email\":\"$USER@example.com\"}"
TOKEN=$(login "$USER" "$PASS")
[ -z "$TOKEN" ] && { echo "تعذّر تسجيل الدخول بالمستخدم التجريبي - هل التطبيق شغال؟"; exit 1; }
curl -s -o /dev/null -X POST $BASE/api/v1/auth/login -H "$J" -d "{\"username\":\"$USER\",\"password\":\"$WRONG\"}"
curl -s -o /dev/null $BASE/api/v1/orders/my -H "Authorization: Bearer $TOKEN" -H "X-Correlation-Id: $CID"
# أسوأ حالة: توكن وكلمة مرور داخل الرابط نفسه
curl -s -o /dev/null "$BASE/api/v1/products?size=1&token=$TOKEN&password=$PASS" -H "X-Correlation-Id: $CID-url"
echo "   تسجيل + دخول صحيح + دخول بكلمة خاطئة + طلب بالتوكن + رابط فيه ?token=...&password=..."
sleep 3

LOGS=$(docker compose logs --no-color --since "$SINCE" 2>/dev/null)
ALL=$(docker compose logs --no-color 2>/dev/null)
SIG=${TOKEN##*.}   # الجزء الأخير من التوكن (التوقيع): فريد لهذا التوكن
echo; echo "2) نبحث عن كل سر في سجلات كل الخدمات:"
found=0
chk() {  # chk "الاسم" "القيمة" "النص"
  if [ -z "$2" ]; then echo "   -  $1: (غير مضبوط)"; return; fi
  if echo "$3" | grep -qF -- "$2"; then echo "   ✘  $1: موجود في السجل!"; found=$((found+1)); else echo "   ✔  $1: غير موجود"; fi
}
chk "كلمة مرور المستخدم"            "$PASS"   "$LOGS"
chk "كلمة المرور الخاطئة"            "$WRONG"  "$LOGS"
chk "توكن JWT كاملاً"                "$TOKEN"  "$LOGS"
chk "توقيع التوكن"                   "$SIG"    "$LOGS"
chk "كلمة مرور المسؤول"              "Admin@12345"  "$ALL"
chk "كلمة مرور قاعدة البيانات/RabbitMQ" "ecommerce_pw" "$ALL"
JWT_SECRET_VAL=$(docker compose exec -T app1 printenv JWT_SECRET 2>/dev/null | tr -d '\r')
chk "سر توقيع JWT"                   "$JWT_SECRET_VAL" "$ALL"
SMTP_PASS_VAL=$( [ -f .env ] && grep '^SMTP_PASS=' .env | cut -d= -f2- | tr -d '\r"' )
chk "كلمة مرور SMTP (Mailtrap) من .env" "$SMTP_PASS_VAL" "$ALL"

echo; echo "3) ما الذي سُجّل فعلاً للطلبين (المسار فقط، بلا ترويسات ولا query):"
echo "$LOGS" | grep -F "\"correlationId\":\"$CID" | sed -E 's/^([^ |]+) *\| .*"msg":"([^"]*)".*$/   \1 | \2/'
echo
[ "$found" = 0 ] && echo "PASS: لا كلمة مرور ولا توكن ولا سر في أي سجل." || echo "FAIL: $found سر ظهر في السجلات"
