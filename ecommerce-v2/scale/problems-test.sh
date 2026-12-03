#!/bin/bash
# المشاكل الخفية عند الانتقال من نسخة إلى 3 نسخ: يُشغّل مرة على "قبل" ومرة على "بعد".
#   قبل:  docker compose -f docker-compose.yml -f docker-compose.scale-before.yml up -d && bash scale/problems-test.sh
#   بعد:  docker compose up -d && bash scale/problems-test.sh
cd "$(dirname "$0")/.." && source scale/common.sh
wait_app
OK=0; BAD=0
pass() { echo "   ✔ $1"; OK=$((OK+1)); }
fail() { echo "   ✘ $1"; BAD=$((BAD+1)); }

echo "1) عدّاد محاولات الدخول الفاشلة (الحد: 5)"
VICTIM="victim$RANDOM"; CODES=""
for i in $(seq 1 10); do
  c=$(curl -s -o /dev/null -w '%{http_code}' -X POST $BASE/api/v1/auth/login -H "$J" -d "{\"username\":\"$VICTIM\",\"password\":\"wrong-$i\"}")
  CODES="$CODES $c"
done
echo "   10 محاولات خاطئة:$CODES"
FIRST429=$(echo $CODES | tr ' ' '\n' | grep -n 429 | head -1 | cut -d: -f1)
if [ "$FIRST429" = "6" ]; then pass "الحظر بدأ بعد 5 محاولات بالضبط (العدّاد مشترك في Redis)"
else fail "الحظر لم يبدأ بعد 5 محاولات (أول 429 عند: ${FIRST429:-لا يوجد}) => كل نسخة تعدّ لوحدها، المهاجم يحصل على أكثر من 5"; fi

echo; echo "2) صورة منتج تُرفع على نسخة وتُطلب من الكل"
ADMIN=$(login admin 'Admin@12345')
PID=$(curl -s -X POST $BASE/api/v1/products -H "$J" -H "Authorization: Bearer $ADMIN" \
  -d '{"name":"Scale image test","price":5,"category":"scale"}' | jid)
IMG=scale/.test-image.png; printf '\x89PNG\r\n\x1a\n\x00\x00\x00\x0dIHDRscale-test-image' > "$IMG"
UP=$(curl -s -D - -o /dev/null -X PUT $BASE/api/v1/products/$PID/image -H "Authorization: Bearer $ADMIN" -F "image=@$IMG;type=image/png")
rm -f "$IMG"
echo "   رُفعت على: $(echo "$UP" | hdr X-Instance)  (HTTP $(echo "$UP" | head -1 | cut -d' ' -f2))"
sleep 1
OKS=0; LINE=""
for i in $(seq 1 9); do
  R=$(curl -s -D - -o /dev/null $BASE/api/v1/products/$PID/image)
  c=$(echo "$R" | head -1 | cut -d' ' -f2); LINE="$LINE $(echo "$R" | hdr X-Instance)=$c"
  [ "$c" = "200" ] && OKS=$((OKS+1))
done
echo "   9 طلبات للصورة:$LINE"
[ "$OKS" = "9" ] && pass "الصورة متاحة من كل النسخ (قرص مشترك)" || fail "الصورة موجودة فقط على قرص النسخة التي رفعتها ($OKS/9)"

echo; echo "3) عنوان العميل (IP) كما تراه النسخ"
NGINX_IP=$(docker compose exec -T nginx hostname -i 2>/dev/null | tr -d '\r' | awk '{print $1}')
SEEN=$(curl -s $BASE/api/v1/instance | sed -n 's/.*"clientIp":"\([^"]*\)".*/\1/p')
echo "   IP الـ Nginx: $NGINX_IP   |   IP العميل كما تراه النسخة: $SEEN"
if [ -n "$SEEN" ] && [ "$SEEN" != "$NGINX_IP" ]; then pass "النسخة ترى عنوان العميل الحقيقي (من X-Forwarded-For)"
else fail "النسخة ترى عنوان الـ Nginx لكل العملاء => كل الزوار 'عميل واحد' (حظر الدخول يصيب الجميع)"; fi

echo; echo "النتيجة: $OK سليم / $BAD مشكلة"
echo "(الإيقاف اللطيف للنسخ يُثبت بـ: bash scale/failover-test.sh)"
