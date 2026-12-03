<?php

declare(strict_types=1);

namespace App\Support;

use Spiral\RoadRunner\GRPC\ContextInterface;

/**
 * المتطلب السادس: سجل خدمة المستودع بصيغة JSON (نفس حقول التطبيق وعامل البريد):
 *   {"ts":"...","level":"INFO","service":"warehouse","instance":"...","correlationId":"...","msg":"...", ...}
 *
 * لماذا /proc/1/fd/1؟ RoadRunner يكلّم عامل PHP عبر stdout (relay: pipes)، فالكتابة على stdout تفسد البروتوكول.
 * /proc/1/fd/1 هو stdout الخاص بـ RoadRunner نفسه (العملية رقم 1 في الحاوية) => يصل مباشرة إلى docker logs.
 */
final class JsonLog
{
    /** @var resource|null */
    private static $out = null;

    public static function info(string $msg, array $fields = []): void { self::write('INFO', $msg, $fields); }
    public static function warn(string $msg, array $fields = []): void { self::write('WARN', $msg, $fields); }
    public static function error(string $msg, array $fields = []): void { self::write('ERROR', $msg, $fields); }

    /** معرّف التتبّع من gRPC metadata (يرسله التطبيق في x-correlation-id). القيم في الـ metadata مصفوفات. */
    public static function correlationId(ContextInterface $ctx): ?string
    {
        $v = $ctx->getValue('x-correlation-id');
        if (is_array($v)) {
            $v = $v[0] ?? null;
        }

        return is_string($v) && preg_match('/^[A-Za-z0-9._-]{8,64}$/', $v) === 1 ? $v : null;
    }

    public static function write(string $level, string $msg, array $fields = []): void
    {
        $line = [
            'ts' => (new \DateTimeImmutable('now', new \DateTimeZone('UTC')))->format('Y-m-d\TH:i:s.v\Z'),
            'level' => $level,
            'service' => 'warehouse',
            'instance' => gethostname() ?: 'warehouse',
        ];
        if (!empty($fields['correlationId'])) {
            $line['correlationId'] = $fields['correlationId'];
        }
        unset($fields['correlationId']);
        $line['msg'] = SecretMasker::mask($msg);
        foreach ($fields as $k => $v) {
            $line[$k] = is_string($v) ? SecretMasker::mask($v) : $v;
        }

        $json = json_encode($line, JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES | JSON_INVALID_UTF8_SUBSTITUTE);
        @fwrite(self::stream(), $json . "\n");
    }

    /** @return resource */
    private static function stream()
    {
        if (self::$out === null) {
            $s = @fopen('/proc/1/fd/1', 'ab');
            self::$out = $s !== false ? $s : STDERR;
        }

        return self::$out;
    }
}
