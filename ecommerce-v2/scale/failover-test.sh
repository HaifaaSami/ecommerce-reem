#!/bin/bash
# إثبات الاستمرارية: ضغط متواصل 75 ثانية، نوقف app2 في الثانية ~15 ونعيد تشغيلها في ~35.
#   bash scale/failover-test.sh          إيقاف لطيف (docker compose stop = SIGTERM)
#   bash scale/failover-test.sh kill     إيقاف مفاجئ (docker compose kill = كأن النسخة انهارت)
cd "$(dirname "$0")/.." && source scale/common.sh
MODE=${1:-stop}
wait_app
use_local_mail
trap restore_mail EXIT
echo "نبدأ الضغط (30 مستخدماً، 75 ثانية، 90% قراءة و10% إنشاء طلبات)..."
MSYS_NO_PATHCONV=1 docker compose run --rm k6 run -q /perf/k6/failover.js &
K6=$!
sleep 20
echo; echo ">>> $(date +%T)  نوقف app2 ($MODE)"; docker compose $MODE app2 >/dev/null 2>&1
sleep 20
echo ">>> $(date +%T)  نعيد تشغيل app2"; docker compose start app2 >/dev/null 2>&1
wait $K6
echo; echo "حالة النسخ الآن:"; docker compose ps app1 app2 app3 --format '  {{.Service}}: {{.Status}}'
