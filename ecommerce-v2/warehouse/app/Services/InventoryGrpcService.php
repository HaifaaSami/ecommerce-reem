<?php

declare(strict_types=1);

namespace App\Services;

use App\Grpc\GetQuantityRequest;
use App\Grpc\GetQuantityResponse;
use App\Grpc\InventoryServiceInterface;
use App\Grpc\ProductQuantity;
use App\Grpc\ReleaseStockRequest;
use App\Grpc\ReleaseStockResponse;
use App\Grpc\ReserveStockRequest;
use App\Grpc\ReserveStockResponse;
use App\Grpc\SetStockRequest;
use App\Grpc\SetStockResponse;
use App\Support\JsonLog;
use Illuminate\Support\Facades\DB;
use Spiral\RoadRunner\GRPC\ContextInterface;
use Spiral\RoadRunner\GRPC\Exception\InvokeException;
use Spiral\RoadRunner\GRPC\StatusCode;

/**
 * خدمة المستودع: تنفّذ العقد proto/inventory.proto.
 * قاعدة بياناتها خاصة بها، ولا يصل إليها التطبيق الأساسي إلا عبر gRPC.
 */
class InventoryGrpcService implements InventoryServiceInterface
{
    // ------------------------------------------------------------------
    // المتطلب السادس: كل نداء gRPC يُسجَّل (JSON) مع معرّف التتبّع القادم من التطبيق،
    // ونتيجته وزمنه. المنطق نفسه لم يتغير: انتقل كما هو إلى الدوال الخاصة *Impl في الأسفل.
    // ------------------------------------------------------------------
    public function GetQuantity(ContextInterface $ctx, GetQuantityRequest $in): GetQuantityResponse
    {
        return $this->traced($ctx, 'GetQuantity', fn () => $this->getQuantityImpl($in),
            fn (GetQuantityResponse $r) => ['result' => 'OK', 'products' => count($r->getQuantities())]);
    }

    public function ReserveStock(ContextInterface $ctx, ReserveStockRequest $in): ReserveStockResponse
    {
        return $this->traced($ctx, 'ReserveStock', fn () => $this->reserveStockImpl($in),
            fn (ReserveStockResponse $r) => [
                'result' => $r->getSuccess() ? 'RESERVED' : 'REJECTED',
                'reservationId' => $in->getReservationId(),
                'items' => count($in->getItems()),
                'detail' => $r->getMessage(),
            ]);
    }

    public function ReleaseStock(ContextInterface $ctx, ReleaseStockRequest $in): ReleaseStockResponse
    {
        return $this->traced($ctx, 'ReleaseStock', fn () => $this->releaseStockImpl($in),
            fn (ReleaseStockResponse $r) => [
                'result' => $r->getReleased() ? 'RELEASED' : 'NOT_RELEASED',
                'reservationId' => $in->getReservationId(),
                'detail' => $r->getMessage(),
            ]);
    }

    public function SetStock(ContextInterface $ctx, SetStockRequest $in): SetStockResponse
    {
        return $this->traced($ctx, 'SetStock', fn () => $this->setStockImpl($in),
            fn (SetStockResponse $r) => ['result' => 'OK', 'productId' => $in->getProductId(), 'quantity' => $r->getQuantity()]);
    }

    /**
     * @template T
     * @param callable(): T $call
     * @param callable(T): array $summary
     * @return T
     */
    private function traced(ContextInterface $ctx, string $method, callable $call, callable $summary)
    {
        $cid = JsonLog::correlationId($ctx);
        $start = microtime(true);
        try {
            $res = $call();
            $fields = $summary($res);
            $ms = (int) round((microtime(true) - $start) * 1000);
            JsonLog::info("gRPC {$method} -> {$fields['result']} ({$ms} ms)",
                ['correlationId' => $cid, 'method' => $method, 'durationMs' => $ms] + $fields);

            return $res;
        } catch (\Throwable $e) {
            $ms = (int) round((microtime(true) - $start) * 1000);
            JsonLog::error("gRPC {$method} -> ERROR ({$ms} ms): " . $e->getMessage(),
                ['correlationId' => $cid, 'method' => $method, 'durationMs' => $ms, 'error' => get_class($e)]);
            throw $e;
        }
    }

    /** 1) معرفة الكمية */
    private function getQuantityImpl(GetQuantityRequest $in): GetQuantityResponse
    {
        $ids = array_map('intval', iterator_to_array($in->getProductIds(), false));

        $rows = $ids === []
            ? collect()
            : DB::table('inventory')->whereIn('product_id', $ids)->pluck('quantity', 'product_id');

        $list = [];
        foreach ($ids as $id) {
            $q = new ProductQuantity();
            $q->setProductId($id);
            $q->setQuantity((int) ($rows[$id] ?? 0)); // منتج غير موجود في المستودع = 0
            $list[] = $q;
        }

        $res = new GetQuantityResponse();
        $res->setQuantities($list);

        return $res;
    }

    /**
     * 2) حجز الكمية: كل الأصناف في معاملة واحدة.
     * الخصم ذري: UPDATE ... WHERE quantity >= المطلوب، فلا يمكن لطلبين متزامنين أخذ آخر قطعة معاً.
     */
    private function reserveStockImpl(ReserveStockRequest $in): ReserveStockResponse
    {
        $rid = trim($in->getReservationId());
        if ($rid === '' || count($in->getItems()) === 0) {
            throw new InvokeException('reservation_id and items are required', StatusCode::INVALID_ARGUMENT);
        }

        $wanted = [];
        foreach ($in->getItems() as $item) {
            if ($item->getQuantity() <= 0) {
                throw new InvokeException('quantity must be positive', StatusCode::INVALID_ARGUMENT);
            }
            $pid = (int) $item->getProductId();
            $wanted[$pid] = ($wanted[$pid] ?? 0) + $item->getQuantity();
        }
        ksort($wanted); // ترتيب ثابت للقفل يمنع الـ deadlock بين طلبين

        try {
            return DB::transaction(function () use ($rid, $wanted) {
                $existing = DB::table('reservations')->where('reservation_id', $rid)->lockForUpdate()->first();
                if ($existing !== null) { // نداء مكرر بنفس المعرّف
                    $ok = $existing->status === 'RESERVED';

                    return $this->reserveResponse($ok, $ok ? 'Already reserved' : 'Reservation was already released');
                }

                foreach ($wanted as $pid => $qty) {
                    $affected = DB::update(
                        'UPDATE inventory SET quantity = quantity - ?, updated_at = ? WHERE product_id = ? AND quantity >= ?',
                        [$qty, now(), $pid, $qty]
                    );
                    if ($affected === 0) {
                        $available = (int) DB::table('inventory')->where('product_id', $pid)->value('quantity');
                        throw new InsufficientStock($pid, $available);
                    }
                }

                DB::table('reservations')->insert([
                    'reservation_id' => $rid, 'status' => 'RESERVED', 'created_at' => now(), 'updated_at' => now(),
                ]);
                foreach ($wanted as $pid => $qty) {
                    DB::table('reservation_items')->insert([
                        'reservation_id' => $rid, 'product_id' => $pid, 'quantity' => $qty,
                    ]);
                }

                return $this->reserveResponse(true, 'Reserved');
            });
        } catch (InsufficientStock $e) {
            return $this->reserveResponse(false, $e->getMessage(), $e->productId, $e->available);
        }
    }

    /** 3) إرجاع الكمية (آمن للتكرار) */
    private function releaseStockImpl(ReleaseStockRequest $in): ReleaseStockResponse
    {
        $rid = trim($in->getReservationId());
        if ($rid === '') {
            throw new InvokeException('reservation_id is required', StatusCode::INVALID_ARGUMENT);
        }

        return DB::transaction(function () use ($rid) {
            $r = DB::table('reservations')->where('reservation_id', $rid)->lockForUpdate()->first();

            if ($r === null) {
                // لم نرَ هذا الحجز بعد (ربما تأخر نداء الحجز): نسجّله "ملغى" حتى لا ينجح لاحقاً فيضيع المخزون
                DB::table('reservations')->insertOrIgnore([
                    'reservation_id' => $rid, 'status' => 'RELEASED', 'created_at' => now(), 'updated_at' => now(),
                ]);

                return $this->releaseResponse(false, 'Unknown reservation (marked as released)');
            }
            if ($r->status === 'RELEASED') {
                return $this->releaseResponse(true, 'Already released');
            }

            $items = DB::table('reservation_items')->where('reservation_id', $rid)->get();
            foreach ($items as $it) {
                DB::update(
                    'UPDATE inventory SET quantity = quantity + ?, updated_at = ? WHERE product_id = ?',
                    [$it->quantity, now(), $it->product_id]
                );
            }
            DB::table('reservations')->where('reservation_id', $rid)
                ->update(['status' => 'RELEASED', 'updated_at' => now()]);

            return $this->releaseResponse(true, 'Released');
        });
    }

    /**
     * 4) تحديد الكمية (إدارة المخزون): تحدد الكمية المتوفرة لمنتج، وتنشئ صفه إن لم يكن موجوداً.
     * upsert واحد ذري (INSERT ... ON CONFLICT DO UPDATE) فلا يتعارض نداءان على نفس المنتج.
     */
    private function setStockImpl(SetStockRequest $in): SetStockResponse
    {
        $pid = (int) $in->getProductId();
        $qty = (int) $in->getQuantity();
        if ($pid <= 0 || $qty < 0) {
            throw new InvokeException('product_id must be positive and quantity must not be negative', StatusCode::INVALID_ARGUMENT);
        }

        DB::table('inventory')->upsert(
            [['product_id' => $pid, 'quantity' => $qty, 'created_at' => now(), 'updated_at' => now()]],
            ['product_id'],
            ['quantity', 'updated_at']
        );

        $r = new SetStockResponse();
        $r->setQuantity($qty);

        return $r;
    }

    private function reserveResponse(bool $ok, string $msg, int $failedProduct = 0, int $available = 0): ReserveStockResponse
    {
        $r = new ReserveStockResponse();
        $r->setSuccess($ok);
        $r->setMessage($msg);
        $r->setFailedProductId($failedProduct);
        $r->setAvailable($available);

        return $r;
    }

    private function releaseResponse(bool $released, string $msg): ReleaseStockResponse
    {
        $r = new ReleaseStockResponse();
        $r->setReleased($released);
        $r->setMessage($msg);

        return $r;
    }
}
