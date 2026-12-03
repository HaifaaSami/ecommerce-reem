#!/bin/bash
# إثبات: توزيع 500 طلب على النسخ الثلاث تحت ضغط (50 مستخدماً متزامناً) عبر Nginx.
#   bash scale/distribution-test.sh            (أو: N=1000 bash scale/distribution-test.sh)
cd "$(dirname "$0")/.." && source scale/common.sh
wait_app
echo "حالة النسخ:"; docker compose ps app1 app2 app3 nginx --format '  {{.Service}}: {{.Status}}'
MSYS_NO_PATHCONV=1 docker compose run --rm k6 run -q -e N=${N:-500} /perf/k6/scale.js
