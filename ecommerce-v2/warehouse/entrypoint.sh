#!/bin/sh
set -e
# لو كان ملف RoadRunner فارغاً كانت الخدمة تخرج بصمت (exit 0): نفشل برسالة واضحة بدلاً من ذلك
[ -s ./rr ] || { echo "ERROR: ./rr (RoadRunner) is missing or empty - rebuild: docker compose build --no-cache warehouse" >&2; exit 1; }
php artisan migrate --force
exec ./rr serve -c .rr.yaml
