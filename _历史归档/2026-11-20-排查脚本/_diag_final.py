import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

diag = r'''#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/$(id -u)
export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock

echo "########## 1. faces 表真实的 preview 值 ##########"
docker exec vega-server-php php -r '
$e = file_get_contents("/var/www/html/.env");
preg_match("/DB_HOST=(.*)/", $e, $h);
preg_match("/DB_DATABASE=(.*)/", $e, $d);
preg_match("/DB_USERNAME=(.*)/", $e, $u);
preg_match("/DB_PASSWORD=(.*)/", $e, $p);
$h = trim($h[1]); $d = trim($d[1]); $u = trim($u[1]); $p = trim($p[1]);
$pdo = new PDO("mysql:host=$h;dbname=$d", $u, $p);

foreach (["faces", "faces_new"] as $t) {
    echo "=== $t ===\n";
    try {
        $sql = "SELECT id, name, preview, preview_hd FROM `$t` WHERE preview IS NOT NULL AND preview <> \"\" LIMIT 5";
        $rows = $pdo->query($sql)->fetchAll(PDO::FETCH_ASSOC);
        if (!$rows) { echo "  (无 preview 数据)\n"; }
        foreach ($rows as $r) {
            echo "  id=" . $r["id"] . "\n";
            echo "    name       = " . $r["name"] . "\n";
            echo "    preview    = " . $r["preview"] . "\n";
            echo "    preview_hd = " . $r["preview_hd"] . "\n";
        }
    } catch (Exception $ex) {
        echo "  err: " . substr($ex->getMessage(), 0, 100) . "\n";
    }
}

// 统计
try {
    $n = $pdo->query("SELECT COUNT(*) FROM faces")->fetchColumn();
    echo "\nfaces 总行数: $n\n";
    $n2 = $pdo->query("SELECT COUNT(*) FROM faces WHERE preview IS NOT NULL AND preview <> \"\"")->fetchColumn();
    echo "有 preview 的行数: $n2\n";
} catch (Exception $ex) {}
' 2>&1 | head -40

echo
echo "########## 2. 直接测一个 CDN 图片 URL ##########"
docker exec vega-server-php php -r '
$e = file_get_contents("/var/www/html/.env");
preg_match("/DB_HOST=(.*)/", $e, $h); preg_match("/DB_DATABASE=(.*)/", $e, $d);
preg_match("/DB_USERNAME=(.*)/", $e, $u); preg_match("/DB_PASSWORD=(.*)/", $e, $p);
$pdo = new PDO("mysql:host=".trim($h[1]).";dbname=".trim($d[1]), trim($u[1]), trim($p[1]));
$rows = $pdo->query("SELECT preview FROM faces WHERE preview IS NOT NULL AND preview <> \"\" LIMIT 3")->fetchAll(PDO::FETCH_ASSOC);
$cdn = rtrim((string) env("ALI_CDN", "https://qn-hscdn2.moyoung.com/"), "/") . "/";
foreach ($rows as $r) {
    $url = (str_starts_with($r["preview"], "http") ? $r["preview"] : $cdn . ltrim($r["preview"], "/"));
    echo "URL: $url\n";
    $ctx = stream_context_create(["http" => ["timeout" => 8, "ignore_errors" => true]]);
    $c = @file_get_contents($url, false, $ctx);
    $code = isset($http_response_header[0]) ? $http_response_header[0] : "?";
    echo "  -> " . $code . " len=" . ($c === false ? 0 : strlen($c)) . "\n";
}
' 2>&1 | head -20
'''

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

sftp = c.open_sftp()
with sftp.file('/tmp/dfin.sh', 'w') as f:
    f.write(diag)
sftp.close()
c.exec_command('docker cp /tmp/dfin.sh jenkins:/tmp/dfin.sh', timeout=60)[1].read()

drv = '''#!/bin/bash
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  /tmp/dfin.sh deploy@10.0.10.14:/tmp/dfin.sh
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  deploy@10.0.10.14 "bash /tmp/dfin.sh"
'''
sftp = c.open_sftp()
with sftp.file('/tmp/dfindrv.sh', 'w') as f:
    f.write(drv)
sftp.close()
c.exec_command('docker cp /tmp/dfindrv.sh jenkins:/tmp/dfindrv.sh', timeout=60)[1].read()

_, o, e = c.exec_command('docker exec jenkins bash /tmp/dfindrv.sh', timeout=400)
print(o.read().decode('utf-8', 'replace'))
er = e.read().decode('utf-8', 'replace')
if er.strip() and 'Authorized' not in er:
    print('STDERR:', er[:300])
c.close()
