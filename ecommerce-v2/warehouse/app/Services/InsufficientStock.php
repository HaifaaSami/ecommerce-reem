<?php

declare(strict_types=1);

namespace App\Services;

/** تُرمى داخل المعاملة لإلغاء كل الخصومات السابقة (الكل أو لا شيء). */
class InsufficientStock extends \RuntimeException
{
    public function __construct(public readonly int $productId, public readonly int $available)
    {
        parent::__construct("Insufficient stock for product {$productId}");
    }
}
