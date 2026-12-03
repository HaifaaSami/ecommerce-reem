<?php

use Illuminate\Database\Migrations\Migration;
use Illuminate\Database\Schema\Blueprint;
use Illuminate\Support\Facades\DB;
use Illuminate\Support\Facades\Schema;

return new class extends Migration
{
    public function up(): void
    {
        // الكمية المتوفرة لكل منتج (قاعدة بيانات المستودع الخاصة)
        Schema::create('inventory', function (Blueprint $t) {
            $t->unsignedBigInteger('product_id')->primary();
            $t->integer('quantity')->default(0);
            $t->timestamps();
        });
        // شبكة أمان أخيرة: القاعدة نفسها ترفض أي كمية سالبة (حتى لو أخطأ الكود)
        DB::statement('ALTER TABLE inventory ADD CONSTRAINT inventory_quantity_non_negative CHECK (quantity >= 0)');

        // سجل الحجوزات: يجعل الحجز والإرجاع آمنين للتكرار (idempotent)
        Schema::create('reservations', function (Blueprint $t) {
            $t->string('reservation_id', 64)->primary();
            $t->string('status', 16); // RESERVED | RELEASED
            $t->timestamps();
        });

        Schema::create('reservation_items', function (Blueprint $t) {
            $t->id();
            $t->string('reservation_id', 64)->index();
            $t->foreign('reservation_id')->references('reservation_id')->on('reservations')->cascadeOnDelete();
            $t->unsignedBigInteger('product_id');
            $t->integer('quantity');
        });
    }

    public function down(): void
    {
        Schema::dropIfExists('reservation_items');
        Schema::dropIfExists('reservations');
        Schema::dropIfExists('inventory');
    }
};
