'use strict';
/** نص بريد تأكيد الطلب (HTML + نص عادي). */

const esc = (s) => String(s ?? '').replace(/[&<>"']/g, (c) => ({
  '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;',
}[c]));

const money = (v) => Number(v).toFixed(2);

function renderOrderEmail(e) {
  const items = e.items || [];
  const subject = `تأكيد استلام طلبك #${e.orderId} | Order #${e.orderId} received`;
  const date = e.createdAt ? new Date(e.createdAt).toLocaleString('en-GB', { timeZone: 'Asia/Damascus' }) : '';

  const text = [
    `مرحباً ${e.customerUsername}،`,
    `استلمنا طلبك رقم #${e.orderId} بتاريخ ${date}، وحالته الآن: ${e.status}.`,
    '',
    ...items.map((i) => `- ${i.productName} × ${i.quantity} = ${money(i.unitPrice * i.quantity)}`),
    '',
    `الإجمالي: ${money(e.totalAmount)}`,
    '',
    'سنرسل لك تحديثاً عند تغيّر حالة الطلب.',
  ].join('\n');

  const rows = items.map((i) => `
      <tr>
        <td style="padding:8px;border-bottom:1px solid #eee">${esc(i.productName)}</td>
        <td style="padding:8px;border-bottom:1px solid #eee;text-align:center">${esc(i.quantity)}</td>
        <td style="padding:8px;border-bottom:1px solid #eee;text-align:left">${money(i.unitPrice)}</td>
        <td style="padding:8px;border-bottom:1px solid #eee;text-align:left">${money(i.unitPrice * i.quantity)}</td>
      </tr>`).join('');

  const html = `<!doctype html>
<html lang="ar" dir="rtl"><body style="margin:0;background:#f5f5f7;font-family:Tahoma,Arial,sans-serif;color:#222">
  <div style="max-width:560px;margin:24px auto;background:#fff;border-radius:10px;overflow:hidden;border:1px solid #e5e5e5">
    <div style="background:#1f6feb;color:#fff;padding:18px 22px;font-size:18px">تم استلام طلبك #${esc(e.orderId)}</div>
    <div style="padding:20px 22px;line-height:1.7">
      <p>مرحباً <b>${esc(e.customerUsername)}</b>،</p>
      <p>شكراً لطلبك. استلمناه بتاريخ ${esc(date)} وحالته الآن <b>${esc(e.status)}</b>.</p>
      <table style="width:100%;border-collapse:collapse;font-size:14px;margin:12px 0">
        <thead><tr style="background:#fafafa">
          <th style="padding:8px;text-align:right">المنتج</th><th style="padding:8px">الكمية</th>
          <th style="padding:8px;text-align:left">السعر</th><th style="padding:8px;text-align:left">المجموع</th>
        </tr></thead>
        <tbody>${rows}</tbody>
      </table>
      <p style="font-size:16px">الإجمالي: <b>${money(e.totalAmount)}</b></p>
      <p style="color:#666;font-size:13px">يمكنك متابعة حالة الطلب لحظياً من صفحة متابعة الطلب.</p>
    </div>
  </div>
</body></html>`;

  return { subject, text, html };
}

module.exports = { renderOrderEmail };
