#!/bin/bash
# إثبات: إيقاف العمّال ثم تشغيلهم لا يضيّع أي بريد، والتطبيق يرد فوراً حتى والعمّال متوقفون.
# يعمل مع Mailpit أو Mailtrap: نتحقق من سطور SENT في سجل العمّال لكل طلب.
#   bash async/worker-stop-test.sh
cd "$(dirname "$0")/.." && source async/common.sh
N=${N:-3}
WAIT=${WAIT:-120}
setup_demo
echo "زبون الاختبار: $CUST <$CUST_EMAIL> ، المنتج #$PID"

echo; echo "1) نوقف عمّال البريد"
docker compose stop email-worker >/dev/null 2>&1 && echo "   email-worker: stopped"
BEFORE=$(qcount email.order-created); BEFORE=${BEFORE:-0}
SINCE=$(date -u +%Y-%m-%dT%H:%M:%SZ)

echo; echo "2) ننشئ $N طلبات والعمّال متوقفون (التطبيق لا ينتظر البريد)"
IDS=""
for i in $(seq 1 $N); do create_order; IDS="$IDS $LAST_ORDER"; done
sleep 2

sent_count() {   # كم طلب من طلباتنا له سطر SENT في السجل
  local logs c=0
  logs=$(docker compose logs --no-color --since "$SINCE" email-worker 2>/dev/null)
  for id in $IDS; do echo "$logs" | grep -q "SENT order #$id " && c=$((c+1)); done
  echo $c
}

echo; echo "3) الرسائل تنتظر في RabbitMQ ولم يُرسل أي بريد"
NOW=$(qcount email.order-created); NOW=${NOW:-0}
show_queues
SENT_BEFORE=$(sent_count)
echo "   طلبات أُرسل بريدها حتى الآن: $SENT_BEFORE من $N"

echo; echo "4) نشغّل العمّال من جديد (ننتظر حتى ${WAIT}s لأن Mailtrap قد يرفض مؤقتاً فيعيد العامل المحاولة)"
docker compose start email-worker >/dev/null 2>&1 && echo "   email-worker: started"
for s in $(seq 1 $WAIT); do
  sleep 1
  [ "$(sent_count)" -ge "$N" ] && break
done
SENT_AFTER=$(sent_count)
show_queues

echo; echo "   ماذا حدث لكل طلب (أي عامل أرسله وكم محاولة):"
LOGS=$(docker compose logs --no-color --since "$SINCE" email-worker 2>/dev/null)
for id in $IDS; do
  echo "$LOGS" | grep -E "(SENT|FAILED|GAVE UP|DUPLICATE) order #$id " \
    | sed -E 's/^([^ |]+) *\| .*"msg":"([^"]*)".*$/\1 | \2/; s/ -> [^ ]+@[^ ]+.*$//' | sed 's/^/     /'
done
RETRIES=$(echo "$LOGS" | grep -c "FAILED order #")

echo
if [ $((NOW - BEFORE)) -ge "$N" ] && [ "$SENT_BEFORE" = "0" ] && [ "$SENT_AFTER" -ge "$N" ]; then
  echo "PASS: $N رسائل انتظرت في الطابور أثناء توقف العمّال، وأُرسل بريد الطلبات كلها ($SENT_AFTER/$N) بعد تشغيلهم. لم يضع شيء."
  [ "$RETRIES" -gt 0 ] && echo "      (حصلت $RETRIES محاولة فاشلة من خدمة البريد الخارجية، وأعاد العامل المحاولة تلقائياً حتى نجحت)"
else
  echo "النتيجة: في الطابور أثناء التوقف +$((NOW - BEFORE)) ، أُرسل قبل التشغيل=$SENT_BEFORE ، بعده=$SENT_AFTER من $N"
  echo "إن بقي شيء: docker compose logs --tail 30 email-worker"
fi
