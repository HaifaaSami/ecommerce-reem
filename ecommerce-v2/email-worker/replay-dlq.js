'use strict';
/**
 * إعادة معالجة رسائل الـ DLQ بعد إصلاح سبب الفشل (مثلاً بعد تصحيح إعدادات SMTP):
 *   docker compose exec email-worker node replay-dlq.js
 * ينقل كل رسالة من email.order-created.dlq إلى email.order-created مع تصفير عدّاد المحاولات.
 */
const amqp = require('amqplib');
const cfg = { amqpUrl: process.env.AMQP_URL || "amqp://guest:guest@localhost:5672" };
const QUEUE = "email.order-created";
const DLQ = "email.order-created.dlq";

(async () => {
  const conn = await amqp.connect(cfg.amqpUrl);
  const ch = await conn.createConfirmChannel();
  let moved = 0;
  for (;;) {
    const msg = await ch.get(DLQ, { noAck: false });
    if (!msg) break;
    const headers = { ...(msg.properties.headers || {}) };
    delete headers['x-attempt'];
    delete headers['x-death'];
    headers['x-replayed-at'] = new Date().toISOString();
    ch.sendToQueue(QUEUE, msg.content, {
      persistent: true, contentType: msg.properties.contentType, messageId: msg.properties.messageId,
      type: msg.properties.type, headers,
    });
    await ch.waitForConfirms();
    ch.ack(msg);
    moved++;
  }
  console.log(`moved ${moved} message(s) from ${DLQ} back to ${QUEUE}`);
  await ch.close();
  await conn.close();
})().catch((e) => { console.error(e.message); process.exit(1); });
