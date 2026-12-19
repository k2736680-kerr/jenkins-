<?php
// Rewrite composer.lock tencent/huawei dist URLs to local file:// after HTTP/1.1 prefetch.
// Composer PHP curl often hits HTTP/2 567 against mirrors.cloud.tencent.com on workers.
$lockFile = $argv[1] ?? 'composer.lock';
$cache = $argv[2] ?? '/tmp/composer-dists-prefetch';
// Optional: rewrite file:// prefix (e.g. file:///app/.composer-dists-prefetch when cache is bind-mounted)
$filePrefix = $argv[3] ?? ('file://' . $cache);
$lock = json_decode(file_get_contents($lockFile), true);
if (!is_array($lock)) {
    fwrite(STDERR, "invalid lock: {$lockFile}\n");
    exit(1);
}
if (!is_dir($cache)) {
    mkdir($cache, 0777, true);
}
$ok = 0;
$fail = 0;
foreach (['packages', 'packages-dev'] as $sec) {
    if (empty($lock[$sec]) || !is_array($lock[$sec])) {
        continue;
    }
    foreach ($lock[$sec] as &$pkg) {
        $url = $pkg['dist']['url'] ?? '';
        if ($url === '' || (strpos($url, 'mirrors.cloud.tencent.com') === false && strpos($url, 'repo.huaweicloud.com') === false)) {
            continue;
        }
        $dest = $cache . '/' . str_replace('/', '__', $pkg['name']) . '-' . str_replace('/', '__', (string) ($pkg['version'] ?? 'ver')) . '.zip';
        $good = is_file($dest) && filesize($dest) > 100;
        if (!$good) {
            for ($i = 1; $i <= 3; $i++) {
                $fp = fopen($dest, 'w');
                $ch = curl_init($url);
                curl_setopt_array($ch, [
                    CURLOPT_FILE => $fp,
                    CURLOPT_FOLLOWLOCATION => true,
                    CURLOPT_HTTP_VERSION => CURL_HTTP_VERSION_1_1,
                    CURLOPT_CONNECTTIMEOUT => 20,
                    CURLOPT_TIMEOUT => 120,
                    CURLOPT_USERAGENT => 'composer-ci-prefetch',
                ]);
                $okCurl = curl_exec($ch);
                $code = (int) curl_getinfo($ch, CURLINFO_HTTP_CODE);
                $err = curl_error($ch);
                curl_close($ch);
                fclose($fp);
                if ($okCurl && $code >= 200 && $code < 300 && is_file($dest) && filesize($dest) > 100) {
                    $good = true;
                    break;
                }
                @unlink($dest);
                fwrite(STDERR, "prefetch retry {$i} {$pkg['name']} http={$code} err={$err}\n");
                sleep(1);
            }
        }
        if (!$good) {
            fwrite(STDERR, "FAIL {$pkg['name']}\n");
            $fail++;
            continue;
        }
        $pkg['dist']['url'] = rtrim($filePrefix, '/') . '/' . basename($dest);
        $ok++;
    }
    unset($pkg);
}
file_put_contents($lockFile, json_encode($lock, JSON_PRETTY_PRINT | JSON_UNESCAPED_SLASHES | JSON_UNESCAPED_UNICODE) . "\n");
fwrite(STDOUT, "prefetch_ok={$ok} fail={$fail}\n");
exit($fail ? 1 : 0);
