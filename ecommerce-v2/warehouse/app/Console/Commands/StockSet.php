<?php

namespace App\Console\Commands;

use Illuminate\Console\Command;
use Illuminate\Support\Facades\DB;

class StockSet extends Command
{
    protected $signature = 'stock:set {product : رقم المنتج (نفس id في التطبيق الأساسي)} {quantity : الكمية}';

    protected $description = 'تحديد كمية منتج في المستودع';

    public function handle(): int
    {
        $product = (int) $this->argument('product');
        $quantity = (int) $this->argument('quantity');
        if ($product <= 0 || $quantity < 0) {
            $this->error('قيم غير صالحة');

            return self::FAILURE;
        }

        DB::table('inventory')->updateOrInsert(
            ['product_id' => $product],
            ['quantity' => $quantity, 'updated_at' => now(), 'created_at' => now()]
        );
        $this->info("Product {$product} quantity = {$quantity}");

        return self::SUCCESS;
    }
}
