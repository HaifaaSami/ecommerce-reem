#!/bin/bash
# أدوات مشتركة لسكربتات المتطلب السادس (Git Bash من مجلد ecommerce-v2)
source "$(dirname "${BASH_SOURCE[0]}")/../scale/common.sh"
PROM=${PROM:-http://localhost:19090}
GRAFANA=${GRAFANA:-http://localhost:3000}
ALERTMANAGER=${ALERTMANAGER:-http://localhost:19093}

# استعلام PromQL => النتيجة JSON كما هي
promq() { curl -s -G "$PROM/api/v1/query" --data-urlencode "query=$1"; }

# حالة تنبيه: firing | pending | inactive
alert_state() {
  if promq "ALERTS{alertname=\"$1\",alertstate=\"firing\"}" | grep -q '"result":\[{'; then echo firing
  elif promq "ALERTS{alertname=\"$1\",alertstate=\"pending\"}" | grep -q '"result":\[{'; then echo pending
  else echo inactive; fi
}

# ينتظر حتى يصل التنبيه للحالة المطلوبة. يطبع الزمن. wait_alert NAME firing|inactive TIMEOUT
wait_alert() {
  local name=$1 want=$2 timeout=${3:-90} st last=""
  for s in $(seq 1 "$timeout"); do
    st=$(alert_state "$name")
    [ "$st" != "$last" ] && echo "   t=${s}s  $name: $st" && last=$st
    [ "$st" = "$want" ] && return 0
    sleep 1
  done
  echo "   لم يصل $name إلى $want خلال ${timeout}s"; return 1
}

# هل وصل بريد تنبيه من Alertmanager إلى Mailpit؟ (العنوان يحوي FIRING أو RESOLVED واسم التنبيه)
alert_mail() {
  curl -s "$MAILPIT/api/v1/messages?limit=100" | grep -o "\"Subject\":\"[^\"]*$1[^\"]*\"" | grep "$2" | head -1 \
    | sed 's/"Subject":"\(.*\)"/\1/'
}
wait_alert_mail() {
  local m
  for s in $(seq 1 ${3:-40}); do
    m=$(alert_mail "$1" "$2"); [ -n "$m" ] && { echo "   بريد التنبيه وصل: $m"; return 0; }
    sleep 1
  done
  echo "   لم يصل بريد $2 لـ $1 (افتح $MAILPIT)"; return 1
}

# أهداف Prometheus: هل يقرأ من كل الخدمات؟
show_targets() {
  promq 'up' | grep -o '"instance":"[^"]*","job":"[^"]*"},"value":\[[0-9.]*,"[01]"' \
    | sed -E 's/"instance":"([^"]*)","job":"([^"]*)"\},"value":\[[0-9.]*,"([01])"/\2 \1 \3/' | sort \
    | awk '{printf "   %-15s %-22s %s\n", $1, $2, ($3=="1" ? "UP" : "DOWN")}'
}
