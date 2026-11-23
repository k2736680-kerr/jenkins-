import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

script = r'''#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/$(id -u)
export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock

VH=/data/volumes/vega-server

echo "########## 1. 找一个无空格的图片 ##########"
IMG_PATH=$(find $VH/uploads -name "*.png" -type f 2>/dev/null | grep -v " " | head -1 | sed "s|$VH/uploads||")
echo "  路径: $IMG_PATH"

echo
echo "########## 2. 直接请求（无空格）##########"
if [ -n "$IMG_PATH" ]; then
  curl -s -m 8 -o /dev/null -w "  HTTP: %{http_code} size=%{size_download} type=%{content_type}\n" \
    "http://127.0.0.1:19999$IMG_PATH"
fi

echo
echo "########## 3. 带空格的路径（URL 编码）##########"
SP_PATH="/vega-project/451/2026-05-09%2017-52-06/y_lwj_2605_02.png"
echo "  路径: $SP_PATH"
curl -s -m 8 -o /dev/null -w "  HTTP: %{http_code} size=%{size_download} type=%{content_type}\n" \
  "http://127.0.0.1:19999$SP_PATH"

echo
echo "########## 4. nginx 日志看实际请求 ##########"
tail -10 /data/logs/vega-server/nginx/access.log 2>/dev/null || docker logs vega-server-nginx 2>&1 | tail -10

echo
echo "########## 5. 页面上图片的实际 URL（模拟带登录的请求）##########"
echo "--- 从容器内查数据库，找 faces 表的 preview ---"
docker exec vega-server-php php -r '
$e = file_get_contents("/var/www/html/.env");
preg_match("/DB_HOST=(.*)/", $e, $h); preg_match("/DB_DATABASE=(.*)/", $e, $d);
preg_match("/DB_USERNAME=(.*)/", $e, $u); preg_match("/DB_PASSWORD=(.*)/", $e, $p);
$pdo = new PDO("mysql:host=".trim($h[1]).";dbname=".trim($d[1]), trim($u[1]), trim($p[1]));
$rows = $pdo->query("SELECT preview FROM faces WHERE preview LIKE \"uploads%\" LIMIT 3")->fetchAll(PDO::FETCH_COLUMN);
if (!$rows) { echo "  faces 表无 uploads 开头的记录\n"; }
foreach ($rows as $r) echo "  preview = $r\n";
' 2>&1 | head -6

echo
echo "########## 6. 关键：检查 nginx 是否 fallback 到 index.php ##########"
echo "--- 请求一个确定存在的静态文件 ---"
TESTF=$(find $VH/uploads -name "*.png" -type f 2>/dev/null | grep -v " " | head -1)
if [ -n "$TESTF" ]; then
  echo "  本地文件: $TESTF"
  echo "  大小: $(stat -c %s $TESTF)"
  REL=${TESTF#$VH/uploads}
  echo "  相对路径: $REL"
  echo "  --- 响应头 ---"
  curl -s -m 8 -D - -o /dev/null "http://127.0.0.1:19999$REL" 2>&1 | head -8
fi
'''

sftp = c.open_sftp()
with sftp.file('/tmp/img2.sh', 'w') as f:
    f.write(script)
sftp.close()
c.exec_command('docker cp /tmp/img2.sh jenkins:/tmp/img2.sh', timeout=60)[1].read()

drv = '''#!/bin/bash
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  /tmp/img2.sh deploy@10.0.10.14:/tmp/img2.sh
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  deploy@10.0.10.14 "bash /tmp/img2.sh"
'''
sftp = c.open_sftp()
with sftp.file('/tmp/img2drv.sh', 'w') as f:
    f.write(drv)
sftp.close()
c.exec_command('docker cp /tmp/img2drv.sh jenkins:/tmp/img2drv.sh', timeout=60)[1].read()

_, o, e = c.exec_command('docker exec jenkins bash /tmp/img2drv.sh', timeout=400)
print(o.read().decode('utf-8', 'replace'))
c.close()
