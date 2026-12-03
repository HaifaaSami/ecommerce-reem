#!/bin/bash
# إثبات 1: اللوحة أثناء ضغط على النظام.
#   bash observe/load-test.sh          ضغط 3 دقائق
#   bash observe/load-test.sh stop     نفس الضغط، ونوقف app2 بعد دقيقة لدقيقة (تراه في اللوحة + تنبيه AppInstanceDown)
# افتح قبل التشغيل: http://localhost:3000  (اللوحة تتحدث كل 5 ثوانٍ)
cd "$(dirname "$0")/.." && source observe/common.sh
MODE=${1:-}
DURATION=${DURATION:-3m}
wait_app
use_local_mail            # مئات الطلبات = مئات الرسائل: إلى Mailpit المحلي بدل حصة Mailtrap
trap restore_mail EXIT
echo "افتح اللوحة الآن: $GRAFANA   (Ecommerce - Observability)"
echo "الضغط: 20 مستخدماً يتصفحون + 3 طلبات شراء/ثانية + طلب خاطئ/ثانية، لمدة $DURATION"
MSYS_NO_PATHCONV=1 docker compose run --rm k6 run -q -e DURATION=$DURATION /perf/k6/observe.js &
K6=$!
if [ "$MODE" = "stop" ]; then
  sleep 60
  echo; echo ">>> $(date +%T)  نوقف app2. راقب: Requests per instance + App instances up + Firing alerts"
  docker compose stop app2 >/dev/null 2>&1
  wait_alert AppInstanceDown firing 60
  sleep 30
  echo ">>> $(date +%T)  نعيد تشغيل app2"; docker compose start app2 >/dev/null 2>&1
fi
wait $K6
echo "حالة التنبيهات الآن:"; for a in AppInstanceDown HighErrorRate EmailQueueBacklog; do echo "   $a: $(alert_state $a)"; done
