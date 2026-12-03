#!/bin/bash
# إثبات 2: تنبيه ينطلق عند إيقاف خدمة (ويصل بريداً إلى Mailpit http://localhost:18025)، ثم يُحل عند عودتها.
#   bash observe/alert-test.sh            إيقاف نسخة من التطبيق (app2)  => AppInstanceDown
#   bash observe/alert-test.sh queue      إيقاف عمّال البريد + طلبات     => EmailWorkersDown + EmailQueueBacklog (امتلاء الطابور)
#   bash observe/alert-test.sh errors     إيقاف خدمة المستودع + طلبات   => InventoryServiceErrors + HighErrorRate (ارتفاع الأخطاء)
#   bash observe/alert-test.sh all        الثلاثة بالترتيب
cd "$(dirname "$0")/.." && source observe/common.sh
WHAT=${1:-instance}
wait_app
PASS=0; FAIL=0
res() { if [ "$1" = 0 ]; then PASS=$((PASS+1)); else FAIL=$((FAIL+1)); fi; }

test_instance() {
  echo; echo "=== إيقاف app2 => AppInstanceDown ==="
  echo ">>> $(date +%T) docker compose stop app2"; docker compose stop app2 >/dev/null 2>&1
  wait_alert AppInstanceDown firing 90; res $?
  wait_alert_mail AppInstanceDown FIRING 40; res $?
  echo "   (في هذه الأثناء الموقع يعمل: $(curl -s -o /dev/null -w '%{http_code}' $BASE/api/v1/products?size=1) عبر app1/app3)"
  echo ">>> $(date +%T) docker compose start app2"; docker compose start app2 >/dev/null 2>&1
  wait_alert AppInstanceDown inactive 180; res $?
  wait_alert_mail AppInstanceDown RESOLVED 60
}

test_queue() {
  echo; echo "=== إيقاف عمّال البريد + 15 طلباً => EmailWorkersDown + EmailQueueBacklog ==="
  use_local_mail; setup_demo
  echo ">>> $(date +%T) docker compose stop email-worker"; docker compose stop email-worker >/dev/null 2>&1
  for i in $(seq 1 15); do create_order >/dev/null; done; echo "   أنشأنا 15 طلباً، رسائلها تنتظر في الطابور"
  wait_alert EmailWorkersDown firing 90; res $?
  wait_alert EmailQueueBacklog firing 90; res $?
  wait_alert_mail EmailQueueBacklog FIRING 40
  echo ">>> $(date +%T) نعيد العمّال (يرسلون الرسائل المنتظرة)"
  SMTP_HOST=mailpit SMTP_PORT=1025 SMTP_SECURE=false SMTP_USER= SMTP_PASS= docker compose up -d email-worker >/dev/null 2>&1
  wait_alert EmailQueueBacklog inactive 120; res $?
  restore_mail
}

test_errors() {
  echo; echo "=== إيقاف خدمة المستودع + طلبات شراء => InventoryServiceErrors + HighErrorRate ==="
  setup_demo
  echo ">>> $(date +%T) docker compose stop warehouse"; docker compose stop warehouse >/dev/null 2>&1
  ( for i in $(seq 1 60); do
      curl -s -o /dev/null -X POST $BASE/api/v1/orders -H "$J" -H "Authorization: Bearer $CTOKEN" \
        -d "{\"items\":[{\"productId\":$PID,\"quantity\":1}]}"; sleep 1
    done ) &
  BG=$!
  echo "   طلبات شراء كل ثانية (ترد 503 لأن المستودع لا يرد)"
  wait_alert InventoryServiceErrors firing 90; res $?
  wait_alert HighErrorRate firing 90; res $?
  wait_alert_mail HighErrorRate FIRING 40
  kill $BG 2>/dev/null; wait $BG 2>/dev/null
  echo ">>> $(date +%T) docker compose start warehouse"; docker compose start warehouse >/dev/null 2>&1
  wait_alert HighErrorRate inactive 150; res $?
}

case "$WHAT" in
  instance) test_instance ;;
  queue)    test_queue ;;
  errors)   test_errors ;;
  all)      test_instance; test_queue; test_errors ;;
  *) echo "الاستعمال: bash observe/alert-test.sh [instance|queue|errors|all]"; exit 1 ;;
esac
echo; echo "النتيجة: $PASS نجح، $FAIL فشل"
[ "$FAIL" = 0 ] && echo "PASS: التنبيهات انطلقت عند المشكلة ووصلت بريداً، ثم حُلّت عند عودة الخدمة." || echo "راجع: $PROM/alerts"
