'use strict';
/**
 * عامل البريد (Worker) - خدمة مستقلة عن التطبيق.
 *
 * يستهلك أحداث "order.created" من الطابور email.order-created ويرسل بريد تأكيد حقيقياً عبر SMTP.
 *
 * لماذا لا تضيع أي رسالة؟
 *  - الطابور durable والرسائل persistent: تبقى في RabbitMQ (وعلى القرص) حتى لو توقف العامل أو RabbitMQ نفسه.
 *  - ack يدوي: لا نؤكد الرسالة إلا بعد نجاح الإرسال. إن مات العامل في المنتصف تعود الرسالة للطابور.
 *
 * عند الفشل:
 *  - المحاولة 1..4  => ننقل الرسالة إلى email.order-created.retry (تنتظر 5 ثوانٍ ثم تعود وحدها للطابور)
 *  - المحاولة 5     => ننقلها إلى email.order-created.dlq (Dead Letter Queue) مع سبب الفشل
 *  - JSON تالف      => nack بدون إعادة => RabbitMQ يرسلها للـ DLQ مباشرة
 *
 * منع التكرار: بعد كل إرسال ناجح نحفظ eventId في Redis. إن وصل نفس الحدث مرة أخرى نتجاهله.
 *
 * المتطلب الخامس: يعمل 3 عمّال على نفس الطابور (competing consumers)، وRabbitMQ يوزع الرسائل بينهم.
 * لو وصلت نسختان من نفس الحدث (النشر "مرة على الأقل") لعاملين في نفس اللحظة، فالفحص القديم
 * (هل أُرسل؟ ثم أرسل ثم سجّل) يسمح لكليهما بالإرسال. الآن كل عامل "يحجز" الحدث أولاً بـ SET NX
 * (عملية ذرية في Redis): واحد فقط ينجح بالحجز ويرسل.
 *
 * المتطلب السادس (المراقبة):
 *  - السجلات JSON سطراً سطراً بنفس حقول التطبيق: ts, level, service, instance, correlationId, msg...
 *    correlationId يصل من التطبيق داخل الرسالة (خاصية correlationId) فنربط البريد بطلب HTTP الأصلي.
 *  - لا كلمات مرور ولا توكنات في السجل (observability.js: mask)، وبريد الزبون يظهر مخفياً جزئياً.
 *  - مقاييس Prometheus على :9100/metrics (عدد الرسائل حسب النتيجة، زمن الإرسال، الرسائل الجارية).
 */
const os = require('os');
const amqp = require('amqplib');
const nodemailer = require('nodemailer');
const Redis = require('ioredis');
const { renderOrderEmail } = require('./email-template');
const { createLogger, maskEmail, Metrics } = require('./observability');

const cfg = {
  amqpUrl: process.env.AMQP_URL || 'amqp://guest:guest@localhost:5672',
  redisUrl: process.env.REDIS_URL || 'redis://localhost:6379',
  maxAttempts: parseInt(process.env.MAX_ATTEMPTS || '5', 10),
  prefetch: parseInt(process.env.PREFETCH || '5', 10),
  failMode: (process.env.FAIL_MODE || 'none').toLowerCase(), // none | always | random  (لتجربة الـ retry و DLQ)
  from: process.env.MAIL_FROM || 'Ecommerce <no-reply@ecommerce.local>',
  fallbackTo: process.env.MAIL_FALLBACK_TO || '',
  smtp: {
    host: process.env.SMTP_HOST || 'localhost',
    port: parseInt(process.env.SMTP_PORT || '1025', 10),
    secure: (process.env.SMTP_SECURE || 'false') === 'true', // true للمنفذ 465
    user: process.env.SMTP_USER || '',
    pass: process.env.SMTP_PASS || '',
  },
};

const QUEUE = 'email.order-created';
const RETRY_QUEUE = 'email.order-created.retry';
const DLQ = 'email.order-created.dlq';
const RETRY_DELAY_S = 5; // = x-message-ttl لطابور الـ retry (يعرّفه التطبيق)

const WORKER_ID = process.env.WORKER_ID || os.hostname();
const log = createLogger('email-worker', WORKER_ID);
const metrics = new Metrics(WORKER_ID);
const METRICS_PORT = parseInt(process.env.METRICS_PORT || '9100', 10);
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

// ---------------------------------------------------------------- Redis (منع التكرار)
const redis = new Redis(cfg.redisUrl, { maxRetriesPerRequest: 1, enableOfflineQueue: false });
redis.on('error', (e) => log.warn(`redis: ${e.message}`));
const sentKey = (eventId) => `email:sent:${eventId}`;

/**
 * يحجز الحدث لهذا العامل (ذرياً). النتيجة:
 *  'claimed' => أنا من سيرسل   'sent' => أُرسل من قبل   'busy' => عامل آخر يرسله الآن
 */
const CLAIM_TTL_S = 60; // إن مات العامل أثناء الإرسال يُفك الحجز وحده بعد دقيقة
async function claim(eventId) {
  try {
    if ((await redis.set(sentKey(eventId), `sending:${WORKER_ID}`, 'EX', CLAIM_TTL_S, 'NX')) === 'OK') return 'claimed';
    return (await redis.get(sentKey(eventId))) === 'sent' ? 'sent' : 'busy';
  } catch {
    return 'claimed'; // Redis معطل => نرسل (الأفضل بريد مكرر نادراً من بريد ضائع)
  }
}
async function markSent(eventId) {
  try { await redis.set(sentKey(eventId), 'sent', 'EX', 7 * 24 * 3600); }
  catch (e) { log.warn(`could not record sent event in redis: ${e.message}`, { eventId }); }
}
async function unclaim(eventId) {
  try { await redis.del(sentKey(eventId)); } catch { /* ينتهي بالـ TTL */ }
}

// ---------------------------------------------------------------- SMTP
const mailer = nodemailer.createTransport({
  host: cfg.smtp.host,
  port: cfg.smtp.port,
  secure: cfg.smtp.secure,
  auth: cfg.smtp.user ? { user: cfg.smtp.user, pass: cfg.smtp.pass } : undefined,
  connectionTimeout: 10000,
  greetingTimeout: 10000,
  socketTimeout: 20000,
});

class PermanentError extends Error {
  constructor(msg) { super(msg); this.permanent = true; }
}

async function sendConfirmation(event) {
  if (cfg.failMode === 'always' || (cfg.failMode === 'random' && Math.random() < 0.5)) {
    throw new Error(`simulated SMTP failure (FAIL_MODE=${cfg.failMode})`);
  }
  const to = event.customerEmail || cfg.fallbackTo;
  if (!to) throw new PermanentError('customer has no email and MAIL_FALLBACK_TO is not set');
  const { subject, text, html } = renderOrderEmail(event);
  const info = await mailer.sendMail({
    from: cfg.from, to, subject, text, html,
    headers: { 'X-Order-Id': String(event.orderId), 'X-Event-Id': event.eventId },
  });
  return { to, messageId: info.messageId };
}

// ---------------------------------------------------------------- معالجة رسالة واحدة
let inFlight = 0;

/** معرّف التتبّع: يضعه التطبيق (OutboxRelay) في خاصية الرسالة، ونحافظ عليه عند إعادة المحاولة */
function correlationOf(msg) {
  const v = msg.properties.correlationId || (msg.properties.headers || {})['x-correlation-id'];
  return typeof v === 'string' && /^[A-Za-z0-9._-]{8,64}$/.test(v) ? v : undefined;
}

async function handle(ch, msg) {
  inFlight++;
  metrics.inFlight = inFlight;
  const correlationId = correlationOf(msg);
  try {
    let event;
    try {
      event = JSON.parse(msg.content.toString('utf8'));
      if (!event || !event.eventId || !event.orderId) throw new Error('missing eventId/orderId');
    } catch (e) {
      log.error(`MALFORMED message ${msg.properties.messageId || '?'} -> DLQ (${e.message})`, { correlationId });
      metrics.count('malformed');
      ch.nack(msg, false, false); // dead-letter => DLQ
      return;
    }

    const headers = { ...(msg.properties.headers || {}) };
    delete headers['x-death']; // RabbitMQ يضيفها عند انتهاء مهلة الـ retry؛ نحن نعدّ المحاولات بأنفسنا في x-attempt
    const attempt = Number(headers['x-attempt'] || 0) + 1;
    const tag = `order #${event.orderId} (event ${event.eventId.slice(0, 8)}) attempt ${attempt}/${cfg.maxAttempts}`;
    const fields = { correlationId, orderId: event.orderId, eventId: event.eventId, attempt };

    const state = await claim(event.eventId);
    if (state === 'sent') {
      log.info(`DUPLICATE ${tag}: email already sent, skipping`, fields);
      metrics.count('duplicate');
      ch.ack(msg);
      return;
    }
    if (state === 'busy') {
      // عامل آخر يرسل نفس الحدث الآن: نؤجل هذه النسخة 5 ثوانٍ (بدون احتساب محاولة) ثم نرى النتيجة
      ch.sendToQueue(RETRY_QUEUE, msg.content, { persistent: true, contentType: 'application/json',
        messageId: msg.properties.messageId, type: msg.properties.type, correlationId, headers });
      await ch.waitForConfirms();
      ch.ack(msg);
      log.info(`BUSY ${tag}: another worker is sending this event, re-check in ${RETRY_DELAY_S}s`, fields);
      metrics.count('busy');
      return;
    }

    const started = Date.now();
    try {
      const { to } = await sendConfirmation(event);
      await markSent(event.eventId);
      ch.ack(msg);
      const durationMs = Date.now() - started;
      metrics.observeSend(durationMs / 1000);
      metrics.count('sent');
      log.info(`SENT ${tag} -> ${maskEmail(to)}`, { ...fields, durationMs, smtp: cfg.smtp.host });
    } catch (err) {
      metrics.observeSend((Date.now() - started) / 1000);
      await unclaim(event.eventId); // نفك الحجز حتى تستطيع المحاولة القادمة (أي عامل) الإرسال
      const props = {
        persistent: true,
        contentType: 'application/json',
        messageId: msg.properties.messageId,
        type: msg.properties.type,
        correlationId,
        headers: { ...headers, 'x-attempt': attempt, 'x-last-error': String(err.message).slice(0, 500) },
      };
      if (attempt < cfg.maxAttempts && !err.permanent) {
        ch.sendToQueue(RETRY_QUEUE, msg.content, props);
        await ch.waitForConfirms(); // النسخة الجديدة محفوظة في RabbitMQ قبل حذف الأصلية
        ch.ack(msg);
        log.warn(`FAILED ${tag}: ${err.message} -> retry in ${RETRY_DELAY_S}s`, fields);
        metrics.count('failed');
      } else {
        props.headers['x-failed-at'] = new Date().toISOString();
        ch.sendToQueue(DLQ, msg.content, props);
        await ch.waitForConfirms();
        ch.ack(msg);
        log.error(`GAVE UP ${tag}: ${err.message} -> moved to DLQ (${DLQ})`, fields);
        metrics.count('dlq');
      }
    }
  } finally {
    inFlight--;
    metrics.inFlight = inFlight;
  }
}

// ---------------------------------------------------------------- الاتصال بـ RabbitMQ
let state = null;
let stopping = false;

/** الطوابير يعرّفها التطبيق (مصدر واحد للإعدادات). ننتظر حتى توجد. */
async function waitForQueues(conn) {
  for (;;) {
    const c = await conn.createChannel();
    c.on('error', () => {}); // checkQueue على طابور غير موجود يغلق القناة: متوقع هنا
    try {
      await c.checkQueue(QUEUE);
      await c.checkQueue(RETRY_QUEUE);
      await c.checkQueue(DLQ);
      await c.close().catch(() => {});
      return;
    } catch {
      log.info('queues not declared yet (start the ecommerce app first), retrying in 3s...');
      await sleep(3000);
    }
  }
}

async function connect() {
  const conn = await amqp.connect(cfg.amqpUrl);
  conn.on('error', (e) => log.warn(`amqp connection error: ${e.message}`));
  conn.on('close', () => {
    if (stopping) return;
    log.warn('amqp connection closed, reconnecting in 5s...');
    state = null;
    metrics.connected = false;
    setTimeout(start, 5000);
  });
  await waitForQueues(conn);
  const ch = await conn.createConfirmChannel();
  ch.on('error', (e) => log.warn(`amqp channel error: ${e.message}`));
  await ch.prefetch(cfg.prefetch); // أقصى عدد رسائل بلا ack في نفس الوقت
  const { consumerTag } = await ch.consume(QUEUE, (msg) => {
    if (msg) handle(ch, msg).catch((e) => log.error(`unexpected handler error: ${e && e.stack ? e.stack : e}`));
  }, { noAck: false });
  state = { conn, ch, consumerTag };
  metrics.connected = true;
  const q = await ch.checkQueue(QUEUE);
  log.info(`ready: consuming "${QUEUE}" (${q.messageCount} waiting) | SMTP ${cfg.smtp.host}:${cfg.smtp.port} | FAIL_MODE=${cfg.failMode}`);
}

async function start() {
  while (!stopping) {
    try { await connect(); return; }
    catch (e) { log.warn(`cannot connect to RabbitMQ: ${e.message} - retrying in 5s`); await sleep(5000); }
  }
}

// ---------------------------------------------------------------- إيقاف نظيف
async function shutdown(signal) {
  if (stopping) return;
  stopping = true;
  log.info(`${signal} received: stop taking new messages, finishing ${inFlight} in progress...`);
  try {
    if (state) await state.ch.cancel(state.consumerTag);
    const deadline = Date.now() + 10000;
    while (inFlight > 0 && Date.now() < deadline) await sleep(100);
    if (state) await state.conn.close(); // أي رسالة لم تُؤكد تعود للطابور تلقائياً
  } catch (e) { log.warn(`shutdown: ${e.message}`); }
  redis.disconnect();
  metrics.close();
  log.info('stopped. Unprocessed messages stay safely in RabbitMQ.');
  process.exit(0);
}
process.on('SIGTERM', () => shutdown('SIGTERM'));
process.on('SIGINT', () => shutdown('SIGINT'));

if (require.main === module) {
  metrics.listen(METRICS_PORT, () => log.info(`metrics on :${METRICS_PORT}/metrics`));
  start();
}
module.exports = { handle, cfg, QUEUE, RETRY_QUEUE, DLQ, metrics };
