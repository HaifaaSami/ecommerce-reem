# خدمة المستودع: Laravel + RoadRunner (خادم gRPC).
# سياق البناء هو جذر المشروع (كي نصل إلى proto/inventory.proto المشترك).
# bookworm: طبقات صورة php:8.4-cli المحفوظة على هذا الجهاز تلفت (ملفات فارغة => exec format error)،
# ونسخة bookworm لها طبقات مختلفة وسليمة. نفس PHP 8.4.
FROM php:8.4-cli-bookworm

RUN apt-get update \
 && apt-get install -y --no-install-recommends git unzip curl ca-certificates libpq-dev protobuf-compiler \
 && docker-php-ext-install pdo_pgsql sockets \
 && rm -rf /var/lib/apt/lists/*

COPY --from=composer:2 /usr/bin/composer /usr/bin/composer
ENV COMPOSER_ALLOW_SUPERUSER=1
WORKDIR /app

# هيكل Laravel + مكتبات gRPC و RoadRunner.
# Composer ينزّل أكثر من 100 مكتبة من GitHub؛ على اتصال ضعيف ينقطع أحياناً تنزيل واحدة فيفشل كل شيء.
# لذلك: إعادة محاولة حتى 6 مرات، والمكتبات التي نزلت تبقى في كاش Composer فلا تُنزَّل مرة أخرى،
# وتنزيلات متوازية أقل. وكل خطوة في طبقة منفصلة: ما نجح يُحفظ في كاش Docker ولا يُعاد.
ENV COMPOSER_MAX_PARALLEL_HTTP=4 COMPOSER_PROCESS_TIMEOUT=600
RUN for i in 1 2 3 4 5 6; do \
      find /app -mindepth 1 -delete; \
      composer create-project laravel/laravel:^12.0 . --no-interaction --prefer-dist && break; \
      echo ">>> composer create-project failed (attempt $i/6), retrying in 10s..."; sleep 10; \
    done \
 && [ -f artisan ] && [ -f vendor/autoload.php ]

RUN for i in 1 2 3 4 5 6; do \
      composer require spiral/roadrunner-grpc spiral/roadrunner-cli google/protobuf --no-interaction && break; \
      echo ">>> composer require failed (attempt $i/6), retrying in 10s..."; sleep 10; \
    done \
 && [ -d vendor/spiral/roadrunner-grpc ] && [ -f vendor/bin/rr ]

# protoc-gen-php-grpc (لتوليد كود PHP من proto): نتأكد أنه نُزّل فعلاً، ونعيد المحاولة إن كان فارغاً.
# (RoadRunner نفسه rr لا ننزّله من هنا: يُنسخ من صورته الرسمية في آخر الملف)
RUN for i in 1 2 3 4 5; do \
      [ -s protoc-gen-php-grpc ] && break; \
      echo "protoc-gen-php-grpc missing/empty, downloading (attempt $i)..."; \
      rm -f protoc-gen-php-grpc; ./vendor/bin/rr download-protoc-binary --no-interaction; sleep 5; \
    done \
 && [ -s protoc-gen-php-grpc ] && chmod +x protoc-gen-php-grpc

# كودنا (فوق هيكل Laravel) + العقد المشترك
COPY proto ./proto
COPY warehouse/app ./app
COPY warehouse/database ./database
COPY warehouse/grpc-worker.php warehouse/.rr.yaml warehouse/patch-composer.php warehouse/entrypoint.sh ./

# توليد كود PHP من العقد proto ثم تفعيله في autoload
RUN mkdir -p generated app/Grpc \
 && protoc --plugin=protoc-gen-php-grpc=./protoc-gen-php-grpc -I proto \
      --php_out=generated --php-grpc_out=generated proto/inventory.proto \
 && cp -r generated/App/Grpc/. app/Grpc/ \
 && php patch-composer.php \
 && composer dump-autoload -o --no-interaction \
 && cp .env.example .env && php artisan key:generate --force

# RoadRunner نفسه: من صورته الرسمية بدل التنزيل من GitHub (التنزيل كان يفشل بصمت ويترك rr فارغاً = 0 بايت،
# فتخرج الخدمة فوراً بلا أي رسالة). آخر خطوة في البناء، فلا شيء بعدها يمكن أن يغيّره.
COPY --from=ghcr.io/roadrunner-server/roadrunner:3.0.0 /usr/bin/rr /app/rr
RUN [ -s rr ] && ./rr --version

EXPOSE 9090
ENTRYPOINT ["sh", "./entrypoint.sh"]
