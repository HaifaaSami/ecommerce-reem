<?php

namespace App\Console\Commands;

use Illuminate\Console\Command;
use Illuminate\Support\Facades\DB;

class StockList extends Command
{
    protected $signature = 'stock:list';

    protected $description = 'عرض كميات المستودع وحالة الحجوزات';

    public function handle(): int
    {
        $this->table(['product_id', 'quantity'], DB::table('inventory')->orderBy('product_id')->get(['product_id', 'quantity'])->map(fn ($r) => (array) $r)->all());
        $this->table(['reservation_id', 'status'], DB::table('reservations')->orderByDesc('created_at')->limit(20)->get(['reservation_id', 'status'])->map(fn ($r) => (array) $r)->all());

        return self::SUCCESS;
    }
}
