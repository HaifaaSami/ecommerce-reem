package ecommerce.observability;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * المتطلب السادس - حماية البيانات: يمسح كلمات المرور والرموز السرية من أي نص قبل أن يُكتب في السجل.
 *
 * هذا "خط دفاع ثانٍ": الكود أصلاً لا يسجّل أجسام الطلبات ولا الترويسات ولا query string،
 * لكن لو مرّ سر بالخطأ داخل رسالة (استثناء من مكتبة، رابط اتصال...) يُستبدل هنا بـ [REDACTED]
 * لأن كل سطر سجل يمر من JsonLogLayout الذي يستدعي mask().
 */
public final class SecretMasker {

    private SecretMasker() {}

    public static final String REDACTED = "[REDACTED]";

    /** JWT: ثلاثة أجزاء base64url يبدأ أولها بـ eyJ (= {" مرمّزة) */
    private static final Pattern JWT = Pattern.compile("eyJ[A-Za-z0-9_-]{5,}\\.[A-Za-z0-9_-]{5,}\\.[A-Za-z0-9_-]*");

    /** Authorization: Bearer xxx  /  Basic xxx */
    private static final Pattern AUTH_SCHEME = Pattern.compile("(?i)\\b(bearer|basic)\\s+[A-Za-z0-9._~+/=-]+");

    /** password=..., "password":"...", token: ..., secret=... (في JSON أو key=value أو query string) */
    private static final Pattern KEY_VALUE = Pattern.compile(
            "(?i)(\"?\\b(?:password|passwd|pwd|pass|secret|token|access_?token|refresh_?token|api_?key|authorization|smtp_pass|jwt_secret)\\b\"?\\s*[:=]\\s*\"?)"
                    + "([^\"\\s,;&}]+)");

    /** user:password@host داخل روابط الاتصال (amqp://, jdbc:postgresql://, smtp://) */
    private static final Pattern URL_CREDENTIALS = Pattern.compile("(://[^:/\\s@]+:)([^@\\s/]+)@");

    public static String mask(String s) {
        if (s == null || s.isEmpty()) return s;
        String out = JWT.matcher(s).replaceAll(REDACTED);
        out = AUTH_SCHEME.matcher(out).replaceAll("$1 " + REDACTED);
        out = replaceGroup2(KEY_VALUE.matcher(out));
        out = replaceGroup2(URL_CREDENTIALS.matcher(out), "@");
        return out;
    }

    private static String replaceGroup2(Matcher m) { return replaceGroup2(m, ""); }

    private static String replaceGroup2(Matcher m, String suffix) {
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String value = m.group(2);
            boolean keep = REDACTED.equals(value) || value.equalsIgnoreCase("bearer") || value.equalsIgnoreCase("basic");
            String replacement = keep ? m.group(0) : m.group(1) + REDACTED + suffix;
            m.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        m.appendTail(sb);
        return sb.toString();
    }
}
