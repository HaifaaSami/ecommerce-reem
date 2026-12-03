<?php
// يضيف مسار الكود المولّد من proto (GPBMetadata) إلى autoload في composer.json
$file = __DIR__ . '/composer.json';
$json = json_decode(file_get_contents($file), true);
$json['autoload']['psr-4']['GPBMetadata\\'] = 'generated/GPBMetadata/';
file_put_contents($file, json_encode($json, JSON_PRETTY_PRINT | JSON_UNESCAPED_SLASHES));
