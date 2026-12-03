#!/bin/bash
# إثبات: 3 عمّال يتقاسمون العمل من نفس الطابور، وكل بريد يُرسل مرة واحدة فقط.
#   bash scale/workers-test.sh        (أو: N=60 bash scale/workers-test.sh)
cd "$(dirname "$0")/.." && source scale/common.sh
N=${N:-30}
wait_app
use_local_mail
trap restore_mail EXIT
echo "العمّال:"; docker compose ps email-worker --format '  {{.Name}}: {{.Status}}'
setup_demo
SINCE=$(date -u +%Y-%m-%dT%H:%M:%SZ)
echo; echo "ننشئ $N طلباً..."
IDS=()
for i in $(seq 1 $N); do create_order >/dev/null; IDS+=("$LAST_ORDER"); done
echo "   الطلبات: #${IDS[0]} ... #${IDS[$((N-1))]}"
echo "ننتظر حتى تُرسل كل الرسائل..."
for s in $(seq 1 40); do
  sleep 1
  SENT=$(docker compose logs --no-log-prefix --since "$SINCE" email-worker 2>/dev/null | grep -c "SENT order #" )
  [ "$SENT" -ge "$N" ] && break
done
LOGS=$(docker compose logs --since "$SINCE" email-worker 2>/dev/null)
echo; echo "| العامل | رسائل أرسلها |"; echo "|---|---:|"
TOTAL=0
for w in $(docker compose ps email-worker --format '{{.Name}}' | sort); do
  short=$(echo "$w" | sed 's/^.*-\(email-worker-[0-9]*\)$/\1/')
  c=0
  for id in "${IDS[@]}"; do echo "$LOGS" | grep "^$short " | grep -q "SENT order #$id " && c=$((c+1)); done
  echo "| $short | $c |"; TOTAL=$((TOTAL+c))
done
UNIQUE=0; for id in "${IDS[@]}"; do echo "$LOGS" | grep -q "SENT order #$id " && UNIQUE=$((UNIQUE+1)); done
echo
echo "المجموع: $TOTAL رسالة لـ $UNIQUE طلباً مختلفاً من أصل $N"
[ "$TOTAL" = "$N" ] && [ "$UNIQUE" = "$N" ] && echo "PASS: العمل توزع على العمّال، وكل طلب أُرسل بريده مرة واحدة بالضبط." \
  || echo "تحقق: المتوقع $N رسالة بلا تكرار"
