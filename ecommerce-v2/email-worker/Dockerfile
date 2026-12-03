# Debian (glibc) بدل Alpine: صورة alpine كانت توقع فوراً بـ segfault (exit 139) على Docker Desktop/WSL
FROM node:20-bookworm-slim
WORKDIR /app
COPY package.json ./
RUN npm install --omit=dev --no-audit --no-fund
COPY *.js ./
USER node
# 9100: مقاييس Prometheus (المتطلب السادس)
# docker stop يرسل SIGTERM => العامل ينهي ما بيده ثم يغلق، وما لم يُنجز يبقى في RabbitMQ
EXPOSE 9100
STOPSIGNAL SIGTERM
CMD ["node", "worker.js"]
