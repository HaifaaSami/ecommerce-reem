<?php

declare(strict_types=1);

use App\Grpc\InventoryServiceInterface;
use App\Services\InventoryGrpcService;
use Spiral\RoadRunner\GRPC\Invoker;
use Spiral\RoadRunner\GRPC\Server;
use Spiral\RoadRunner\Worker;

// RoadRunner يشغّل هذا الملف كعامل (worker) طويل العمر ويمرّر له نداءات gRPC.
require __DIR__ . '/vendor/autoload.php';

$app = require __DIR__ . '/bootstrap/app.php';
$app->make(Illuminate\Contracts\Console\Kernel::class)->bootstrap(); // تهيئة Laravel (قاعدة البيانات...)

$server = new Server(new Invoker(), ['debug' => false]);
$server->registerService(InventoryServiceInterface::class, new InventoryGrpcService());
$server->serve(Worker::create());
