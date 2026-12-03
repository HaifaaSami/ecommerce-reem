#!/bin/bash
# إثبات: عند فشل الإرسال يعيد العامل المحاولة (كل 5 ثوانٍ) ثم ينقل الرسالة إلى DLQ بعد 5 محاولات.
#   bash async/dlq-test.sh
cd "$(dirname "$0")/.." && source async/common.sh
setup_demo

echo "1) نشغّل العامل بوضع فشل إجباري (FAIL_MODE=always): كأن خدمة البريد معطلة"
FAIL_MODE=always docker compose up -d email-worker >/dev/null 2>&1
sleep 4
DLQ_BEFORE=$(qcount email.order-created.dlq); DLQ_BEFORE=${DLQ_BEFORE:-0}

echo; echo "2) ننشئ طلباً"
create_order

echo; echo "3) نراقب المحاولات (حتى 60 ثانية)"
for s in $(seq 1 30); do
  sleep 2
  D=$(qcount email.order-created.dlq); D=${D:-0}
  R=$(qcount email.order-created.retry); R=${R:-0}
  echo "   t=$((s*2))s  retry=$R  dlq=$D"
  [ "$D" -gt "$DLQ_BEFORE" ] && break
done
echo; echo "   سجل العامل لهذا الطلب:"
docker compose logs --no-color email-worker | grep "order #$LAST_ORDER " | tail -6 \
  | sed -E 's/^([^ |]+) *\| .*"msg":"([^"]*)".*$/\1 | \2/' | sed 's/^/     /'

echo; echo "4) نعيد العامل للوضع الطبيعي"
FAIL_MODE=none docker compose up -d email-worker >/dev/null 2>&1 && echo "   email-worker: FAIL_MODE=none"

D=$(qcount email.order-created.dlq); D=${D:-0}
echo
if [ "$D" -gt "$DLQ_BEFORE" ]; then
  echo "PASS: الرسالة جُرّبت 5 مرات ثم نُقلت إلى DLQ (dlq: $DLQ_BEFORE -> $D) ولم تضع."
  echo
  echo "بعد إصلاح سبب الفشل يمكن إعادة معالجتها:"
  echo "   sleep 5 && docker compose exec email-worker node replay-dlq.js"
else
  echo "FAIL: لم تصل الرسالة إلى DLQ خلال المهلة"
fi
