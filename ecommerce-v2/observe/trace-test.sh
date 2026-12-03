#!/bin/bash
# إثبات 3: تتبّع رحلة طلب واحد من بدايته لنهايته بمعرّف واحد (Correlation ID):
#   Nginx -> نسخة التطبيق -> خدمة المستودع (gRPC) -> RabbitMQ -> البث اللحظي (النسخ الثلاث) -> عامل البريد
#   bash observe/trace-test.sh
cd "$(dirname "$0")/.." && source observe/common.sh
wait_app
use_local_mail; trap restore_mail EXIT
setup_demo
CID="trace-$(date +%s)-$RANDOM"
SINCE=$(date -u +%Y-%m-%dT%H:%M:%SZ)
echo "معرّف التتبّع: $CID"
echo; echo "1) طلب شراء واحد مع الترويسة X-Correlation-Id"
OUT=$(curl -s -D - -X POST $BASE/api/v1/orders -H "$J" -H "Authorization: Bearer $CTOKEN" -H "X-Correlation-Id: $CID" \
  -d "{\"items\":[{\"productId\":$PID,\"quantity\":1}]}")
ORDER=$(echo "$OUT" | grep -o '"id":[0-9]*' | head -1 | cut -d: -f2)
echo "   الرد: $(echo "$OUT" | head -1 | tr -d '\r') ، طلب #$ORDER ، خدمته $(echo "$OUT" | hdr X-Instance) ، X-Correlation-Id: $(echo "$OUT" | hdr X-Correlation-Id)"

echo; echo "2) ننتظر حتى يرسل العامل البريد..."
for s in $(seq 1 60); do
  docker compose logs --no-color --since "$SINCE" email-worker 2>/dev/null | grep -F "$CID" | grep -q 'SENT order' && break
  sleep 1
done
sleep 2

echo; echo "3) كل سطور السجل التي تحمل $CID ، من كل الخدمات، مرتبة بالوقت:"
echo
docker compose logs --no-color -t --since "$SINCE" nginx app1 app2 app3 warehouse email-worker 2>/dev/null \
  | grep -F "$CID" > .trace.log
awk '{
  c=$1; t=$3; line=$0
  # المستودع: RoadRunner يغلّف سطر JSON الخاص بنا كنص داخل سطر JSON خاص به => نأخذ سطرنا الداخلي
  i=index(line, "{\\\"ts\\\""); if (i>0) { line=substr(line,i); gsub(/\\"/, "\"", line) }
  svc=""; inst=""; msg=""
  if (match(line, /"service":"[^"]*"/)) svc=substr(line, RSTART+11, RLENGTH-12)
  if (match(line, /"instance":"[^"]*"/)) inst=substr(line, RSTART+12, RLENGTH-13)
  if (match(line, /"msg":"([^"\\]|\\.)*"/)) msg=substr(line, RSTART+7, RLENGTH-8)
  gsub(/\\"/, "\"", msg)
  if (svc=="email-worker" || svc=="warehouse" || svc=="nginx") where=svc; else where=svc "/" inst
  printf "%s\t%s\t%s\n", t, where, msg
}' .trace.log | sort | awk -F'\t' '{ printf "  %s  %-22s %s\n", substr($1,12,12), $2, $3 }'
echo
N=$(wc -l < .trace.log | tr -d ' ')
have() { grep -q "^$1" .trace.log && echo "✔" || echo "✘"; }   # اسم الحاوية في أول السطر
echo "   $N سطر:  nginx $(have nginx)   التطبيق $(have app)   المستودع $(have warehouse)   عامل البريد $(have email-worker)"
APPS=$(grep -o '^app[0-9]' .trace.log | sort -u | wc -l | tr -d ' ')
echo "   النسخ التي ظهرت في الرحلة: $APPS (النسخة التي خدمت الطلب + البث اللحظي من كل النسخ)"
if [ "$(have nginx)$(have app)$(have warehouse)$(have email-worker)" = "✔✔✔✔" ]; then
  echo "PASS: رحلة الطلب #$ORDER كاملة من Nginx حتى البريد، بمعرّف واحد."
else
  echo "ناقص: انظر .trace.log"
fi
echo "(للبحث يدوياً: docker compose logs | grep $CID)"
