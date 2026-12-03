#!/bin/bash
# أدوات مشتركة لسكربتات المتطلب الرابع (تشغيل من مجلد ecommerce-v2 في Git Bash)
BASE=${BASE:-http://localhost:8080}
MAILPIT=${MAILPIT:-http://localhost:18025}
J='Content-Type: application/json'
tok() { sed -n 's/.*"accessToken":"\([^"]*\)".*/\1/p'; }
jid() { sed -n 's/^{"id":\([0-9]*\).*/\1/p'; }

login() { curl -s -X POST $BASE/api/v1/auth/login -H "$J" -d "{\"username\":\"$1\",\"password\":\"$2\"}" | tok; }

# عدد الرسائل في طابور
qcount() {
  docker compose exec -T rabbitmq rabbitmqctl -q --no-table-headers list_queues name messages 2>/dev/null \
    | awk -v q="$1" '$1==q {print $2}' | tr -d '\r'
}
show_queues() {
  echo "   الطوابير (عدد الرسائل):"
  docker compose exec -T rabbitmq rabbitmqctl -q --no-table-headers list_queues name messages 2>/dev/null \
    | grep email | sed 's/^/     /'
}
# عدد الرسائل التي وصلت لعنوان معيّن في Mailpit
mailcount() { curl -s "$MAILPIT/api/v1/messages?limit=1000" | grep -o "\"Address\":\"$1\"" | wc -l | tr -d ' '; }

# منتج بكمية كبيرة + زبون جديد له بريد. يضبط: ADMIN PID CUST CUST_PASS CUST_EMAIL CTOKEN
setup_demo() {
  ADMIN=$(login admin 'Admin@12345')
  [ -z "$ADMIN" ] && { echo "admin login failed - is the app running?"; exit 1; }
  PID=$(curl -s -X POST $BASE/api/v1/products -H "$J" -H "Authorization: Bearer $ADMIN" \
    -d '{"name":"Async demo item","price":19.99,"category":"async-demo"}' | jid)
  curl -s -o /dev/null -X PUT $BASE/api/v1/products/$PID/stock -H "$J" -H "Authorization: Bearer $ADMIN" -d '{"quantity":10000}'
  CUST="cust$RANDOM$RANDOM"; CUST_PASS="password123"; CUST_EMAIL="$CUST@example.com"
  curl -s -o /dev/null -X POST $BASE/api/v1/auth/register -H "$J" \
    -d "{\"username\":\"$CUST\",\"password\":\"$CUST_PASS\",\"email\":\"$CUST_EMAIL\"}"
  CTOKEN=$(login $CUST $CUST_PASS)
}

# ينشئ طلباً ويطبع رقمه وزمن الرد
create_order() {
  local out code t id
  out=$(curl -s -w '\n%{http_code} %{time_total}' -X POST $BASE/api/v1/orders -H "$J" -H "Authorization: Bearer $CTOKEN" \
    -d "{\"items\":[{\"productId\":$PID,\"quantity\":1}]}")
  id=$(echo "$out" | head -1 | jid); read code t <<< "$(echo "$out" | tail -1)"
  echo "   POST /orders => $code ، طلب #$id ، زمن الرد $(awk -v t=$t 'BEGIN{printf "%.0f", t*1000}')ms"
  LAST_ORDER=$id
}
