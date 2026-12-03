<?php

declare(strict_types=1);

namespace App\Support;

/** نفس قواعد SecretMasker في التطبيق (Java) وعامل البريد (Node): لا كلمات مرور ولا توكنات في السجل. */
final class SecretMasker
{
    public const REDACTED = '[REDACTED]';

    public static function mask(string $s): string
    {
        if ($s === '') {
            return $s;
        }
        $s = preg_replace('/eyJ[A-Za-z0-9_-]{5,}\.[A-Za-z0-9_-]{5,}\.[A-Za-z0-9_-]*/', self::REDACTED, $s) ?? $s;
        $s = preg_replace('/\b(bearer|basic)\s+[A-Za-z0-9._~+\/=-]+/i', '$1 ' . self::REDACTED, $s) ?? $s;
        $s = preg_replace_callback(
            '/("?\b(?:password|passwd|pwd|pass|secret|token|access_?token|refresh_?token|api_?key|authorization|smtp_pass|jwt_secret)\b"?\s*[:=]\s*"?)([^"\s,;&}]+)/i',
            static fn (array $m) => in_array(strtolower($m[2]), ['[redacted]', 'bearer', 'basic'], true) ? $m[0] : $m[1] . self::REDACTED,
            $s
        ) ?? $s;

        return preg_replace('#(://[^:/\s@]+:)([^@\s/]+)@#', '$1' . self::REDACTED . '@', $s) ?? $s;
    }
}
