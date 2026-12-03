#!/bin/bash
# فحص سريع: هل المراقبة كلها شغالة؟  bash observe/check.sh
cd "$(dirname "$0")/.." && source observe/common.sh
ok=0; bad=0
chk() { if eval "$2" >/dev/null 2>&1; then echo "  ✔ $1"; ok=$((ok+1)); else echo "  ✘ $1"; bad=$((bad+1)); fi; }
echo "1) الخدمات"
chk "Prometheus يرد ($PROM)"        "curl -sf $PROM/-/ready"
chk "Alertmanager يرد ($ALERTMANAGER)" "curl -sf $ALERTMANAGER/-/ready"
chk "Grafana يرد ($GRAFANA)"        "curl -sf $GRAFANA/api/health"
chk "قواعد التنبيه محمّلة"          "curl -s $PROM/api/v1/rules | grep -q AppInstanceDown"
chk "لوحة Grafana موجودة"           "curl -s '$GRAFANA/api/search?query=Ecommerce' | grep -q ecommerce-observability"
chk "/actuator مقفول من الخارج (404)" "[ \"\$(curl -s -o /dev/null -w '%{http_code}' $BASE/actuator/prometheus)\" = 404 ]"
chk "مقاييس التطبيق: http_server_requests"  "promq 'http_server_requests_seconds_count' | grep -q '\"result\":\[{'"
chk "مقاييس الطابور من RabbitMQ"   "promq 'rabbitmq_queue_messages_ready{queue=\"email.order-created\"}' | grep -q '\"result\":\[{'"
chk "مقاييس عمّال البريد"          "promq 'email_worker_connected' | grep -q '\"result\":\[{'"
echo; echo "2) أهداف Prometheus (UP = يقرأ مقاييسها)"
show_targets
echo; echo "3) معرّف التتبّع يرجع في الرد"
CID=$(curl -s -D - -o /dev/null "$BASE/api/v1/products?size=1" | hdr X-Correlation-Id)
[ -n "$CID" ] && echo "  ✔ X-Correlation-Id: $CID" || echo "  ✘ لا يوجد X-Correlation-Id في الرد"
echo; echo "النتيجة: $ok سليم، $bad مشكلة"
