#!/bin/bash
# يجهّز عرض التحديثات اللحظية: منتج بكمية، وزبونان (لكل منهما طلب) لتجربة الصلاحيات.
#   bash async/realtime-setup.sh
cd "$(dirname "$0")/.." && source async/common.sh
setup_demo
A_USER=$CUST; A_TOKEN=$CTOKEN
create_order >/dev/null; A_ORDER=$LAST_ORDER
# زبون ثانٍ وطلبه (لنثبت أن الأول لا يستطيع متابعته)
CUST="other$RANDOM"; curl -s -o /dev/null -X POST $BASE/api/v1/auth/register -H "$J" -d "{\"username\":\"$CUST\",\"password\":\"password123\"}"
CTOKEN=$(login $CUST password123); create_order >/dev/null; B_ORDER=$LAST_ORDER

cat <<MSG

جاهز. افتح نافذتين جنباً إلى جنب:

  لوحة المسؤول:  $BASE/realtime/admin.html     (admin / Admin@12345)
  صفحة الزبون:   $BASE/realtime/customer.html  ($A_USER / password123)

خطوات العرض:
  1) في صفحة الزبون: رقم المنتج = $PID ، ثم "أنشئ الطلب"
       => الطلب يظهر فوراً في لوحة المسؤول (مع وميض) بدون تحديث
  2) في لوحة المسؤول: اضغط "موافقة" على الطلب
       => الحالة تتغير فوراً في صفحة الزبون إلى "تمت الموافقة"
  3) اختبار الصلاحيات في صفحة الزبون:
       - رقم طلب زبون آخر = $B_ORDER  ثم "اشترك في طلب غيري"   => مرفوض (Not your order)
       - "اشترك في قناة المسؤول"                              => مرفوض (ADMIN role required)
       - طلبه هو #$A_ORDER                                   => مسموح
MSG
