#!/bin/bash
# أدوات مشتركة لسكربتات المتطلب الخامس (Git Bash من مجلد ecommerce-v2)
source "$(dirname "${BASH_SOURCE[0]}")/../async/common.sh"
hdr() { grep -i "^$1:" | head -1 | cut -d' ' -f2- | tr -d '\r'; }
wait_app() {
  # ننتظر حتى تصبح النسخ الثلاث healthy، وإلا يذهب كل الضغط لنسخة واحدة ويصبح الاختبار بلا معنى
  local h
  for s in $(seq 1 80); do
    h=$(docker compose ps app1 app2 app3 --format '{{.Status}}' 2>/dev/null | grep -c '(healthy)')
    if [ "$h" = "3" ] && [ "$(curl -s -o /dev/null -w '%{http_code}' $BASE/api/v1/instance)" = "200" ]; then
      [ "$s" -gt 1 ] && echo "   النسخ الثلاث جاهزة (healthy)"
      sleep 3; return 0
    fi
    [ $((s % 5)) = 1 ] && echo "   ننتظر جاهزية app1 app2 app3 ... (healthy الآن: ${h:-0}/3)"
    sleep 3
  done
  echo "النسخ الثلاث لم تصبح healthy خلال 4 دقائق:"; docker compose ps app1 app2 app3; exit 1
}

# اختبارات الضغط تنشئ مئات الطلبات = مئات الرسائل. Mailtrap المجاني يحدّ عدد الرسائل،
# فنوجّه العمّال مؤقتاً إلى Mailpit المحلي ثم نعيدهم لإعدادات .env في النهاية.
use_local_mail() {
  echo "(مؤقتاً: العمّال يرسلون إلى Mailpit المحلي حتى لا نستهلك حصة Mailtrap)"
  SMTP_HOST=mailpit SMTP_PORT=1025 SMTP_SECURE=false SMTP_USER= SMTP_PASS= \
    docker compose up -d email-worker >/dev/null 2>&1
  sleep 3
}
restore_mail() {
  docker compose up -d email-worker >/dev/null 2>&1 && echo "(أُعيد العمّال إلى إعدادات البريد في .env)"
}
