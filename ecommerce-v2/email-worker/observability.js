'use strict';
/**
 * المتطلب السادس: أدوات المراقبة لعامل البريد (بدون مكتبات إضافية).
 *  - createLogger: سجل JSON سطراً سطراً بنفس حقول التطبيق وخدمة المستودع.
 *  - mask: يمسح كلمات المرور والتوكنات من أي نص قبل كتابته (نفس قواعد SecretMasker في Java و PHP).
 *  - Metrics: صفحة /metrics بصيغة Prometheus النصية.
 */
const http = require('http');

const REDACTED = '[REDACTED]';
function mask(input) {
  if (input === undefined || input === null) return input;
  let s = String(input);
  s = s.replace(/eyJ[A-Za-z0-9_-]{5,}\.[A-Za-z0-9_-]{5,}\.[A-Za-z0-9_-]*/g, REDACTED);
  s = s.replace(/\b(bearer|basic)\s+[A-Za-z0-9._~+/=-]+/gi, `$1 ${REDACTED}`);
  s = s.replace(
    /("?\b(?:password|passwd|pwd|pass|secret|token|access_?token|refresh_?token|api_?key|authorization|smtp_pass|jwt_secret)\b"?\s*[:=]\s*"?)([^"\s,;&}]+)/gi,
    (m, key, value) => (['[redacted]', 'bearer', 'basic'].includes(value.toLowerCase()) ? m : key + REDACTED));
  s = s.replace(/(:\/\/[^:/\s@]+:)([^@\s/]+)@/g, `$1${REDACTED}@`);
  return s;
}

/** reem.k@example.com => r***@example.com (نعرف لمن أُرسل دون كشف البريد كاملاً) */
function maskEmail(email) {
  if (!email || typeof email !== 'string' || !email.includes('@')) return email;
  const [user, domain] = email.split('@');
  return `${user.slice(0, 1)}***@${domain}`;
}

function createLogger(service, instance) {
  const write = (level, msg, fields = {}) => {
    const { correlationId, ...rest } = fields || {};
    const line = { ts: new Date().toISOString(), level, service, instance };
    if (correlationId) line.correlationId = correlationId;
    line.msg = mask(msg);
    for (const [k, v] of Object.entries(rest)) {
      if (v !== undefined) line[k] = typeof v === 'string' ? mask(v) : v;
    }
    process.stdout.write(JSON.stringify(line) + '\n');
  };
  return {
    info: (msg, f) => write('INFO', msg, f),
    warn: (msg, f) => write('WARN', msg, f),
    error: (msg, f) => write('ERROR', msg, f),
  };
}

const RESULTS = ['sent', 'failed', 'dlq', 'duplicate', 'busy', 'malformed'];
const BUCKETS = [0.05, 0.1, 0.25, 0.5, 1, 2.5, 5, 10, 30];

class Metrics {
  constructor(worker) {
    this.worker = worker;
    this.counts = Object.fromEntries(RESULTS.map((r) => [r, 0]));
    this.buckets = BUCKETS.map(() => 0);
    this.sum = 0;
    this.total = 0;
    this.inFlight = 0;
    this.connected = false;
    this.startTime = Date.now() / 1000;
    this.server = null;
  }

  count(result) { if (result in this.counts) this.counts[result]++; }

  observeSend(seconds) {
    this.sum += seconds;
    this.total++;
    BUCKETS.forEach((b, i) => { if (seconds <= b) this.buckets[i]++; });
  }

  render() {
    const w = `worker="${this.worker}"`;
    const out = [];
    out.push('# HELP email_worker_messages_total Messages handled by the email worker, by result');
    out.push('# TYPE email_worker_messages_total counter');
    for (const r of RESULTS) out.push(`email_worker_messages_total{${w},result="${r}"} ${this.counts[r]}`);
    out.push('# HELP email_worker_send_duration_seconds Time to send one email over SMTP');
    out.push('# TYPE email_worker_send_duration_seconds histogram');
    BUCKETS.forEach((b, i) => out.push(`email_worker_send_duration_seconds_bucket{${w},le="${b}"} ${this.buckets[i]}`));
    out.push(`email_worker_send_duration_seconds_bucket{${w},le="+Inf"} ${this.total}`);
    out.push(`email_worker_send_duration_seconds_sum{${w}} ${this.sum}`);
    out.push(`email_worker_send_duration_seconds_count{${w}} ${this.total}`);
    out.push('# HELP email_worker_in_flight Messages being processed right now');
    out.push('# TYPE email_worker_in_flight gauge');
    out.push(`email_worker_in_flight{${w}} ${this.inFlight}`);
    out.push('# HELP email_worker_connected 1 when the worker is consuming from RabbitMQ');
    out.push('# TYPE email_worker_connected gauge');
    out.push(`email_worker_connected{${w}} ${this.connected ? 1 : 0}`);
    out.push('# HELP email_worker_start_time_seconds Start time of the worker process');
    out.push('# TYPE email_worker_start_time_seconds gauge');
    out.push(`email_worker_start_time_seconds{${w}} ${this.startTime}`);
    return out.join('\n') + '\n';
  }

  listen(port, onReady) {
    this.server = http.createServer((req, res) => {
      if (req.url === '/metrics') {
        res.writeHead(200, { 'Content-Type': 'text/plain; version=0.0.4' });
        res.end(this.render());
      } else {
        res.writeHead(404); res.end();
      }
    });
    this.server.listen(port, '0.0.0.0', onReady);
  }

  close() { if (this.server) this.server.close(); }
}

module.exports = { mask, maskEmail, createLogger, Metrics };
