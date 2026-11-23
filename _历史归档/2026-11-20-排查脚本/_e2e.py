import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

e2e = r'''#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/$(id -u)
export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock
set -o pipefail

REG=moyoung-cn-guangzhou.cr.volces.com
BASE=$REG/service/php-runtime:8.2-fpm-arm64
OUT=$REG/service/vega-server:r9-e2e
WORK=/tmp/vega-e2e

echo "########## 1. 准备 ##########"
docker rmi -f $OUT 2>/dev/null | tail -1
rm -rf $WORK && mkdir -p $WORK/docker/8.2
cd $WORK || exit 1
tar xzf /tmp/_bundle.tar.gz -C docker/8.2/
mv docker/8.2/.dockerignore . 2>/dev/null || true

# 造一个真能跑的 Laravel 最小骨架（index.php 会走 FPM）
cat > composer.json <<'JSON'
{"name":"moyoung/vega-server-test","require":{"php":"^8.1"}}
JSON
echo '{}' > composer.lock
mkdir -p public bootstrap storage/framework/cache storage/framework/sessions \
         storage/framework/views storage/logs storage/app/public
cat > public/index.php <<'PHP'
<?php
// 最小路由：验证 FPM 真的在解析 PHP
header('Content-Type: text/plain');
echo "VEGA_E2E_OK\n";
echo "php=" . PHP_VERSION . "\n";
echo "sapi=" . php_sapi_name() . "\n";
echo "time=" . date('c') . "\n";
echo "grpc=" . (extension_loaded('grpc') ? 'yes' : 'no') . "\n";
echo "upload_dir_writable=" . (is_writable(__DIR__ . '/../storage/app/public') ? 'yes' : 'no') . "\n";
PHP
cat > artisan <<'PHP'
<?php echo "artisan\n";
PHP
cat > bootstrap/app.php <<'PHP'
<?php
PHP

echo "  index.php 已造好（会输出 VEGA_E2E_OK）"

echo
echo "########## 2. 构建 ##########"
date '+%H:%M:%S start'
docker build --build-arg RUNTIME_IMAGE=$BASE -f docker/8.2/Dockerfile -t $OUT . 2>&1 \
  | grep -E "^Step 1/|^Step 2/|Successfully|ERROR" | head -6
echo "  rc=${PIPESTATUS[0]}"
date '+%H:%M:%S end'

echo
echo "########## 3. 用 compose 起两个容器 ##########"
mkdir -p $WORK/stack
cat > $WORK/stack/docker-compose.yaml <<YAML
services:
  php:
    image: $OUT
    container_name: e2e-php
    entrypoint: ["/usr/local/bin/start-php-fpm"]
    user: "0:0"
    networks: [e2e-net]
    volumes:
      - $WORK/uploads:/var/www/html/storage/app
    restart: "no"
  nginx:
    image: $OUT
    container_name: e2e-nginx
    entrypoint: ["/usr/local/bin/start-nginx"]
    user: "0:0"
    ports: ["18888:80"]
    depends_on: [php]
    networks: [e2e-net]
    volumes:
      - $WORK/uploads:/var/www/html/storage/app:ro
    restart: "no"
networks:
  e2e-net:
    driver: bridge
YAML

mkdir -p $WORK/uploads
cd $WORK/stack
docker compose down -v 2>/dev/null | tail -1
docker compose up -d 2>&1 | tail -6

echo
echo "########## 4. 等待就绪 ##########"
for i in $(seq 1 20); do
  code=$(curl -s -m 3 -o /dev/null -w '%{http_code}' http://127.0.0.1:18888/ 2>/dev/null)
  echo "  poll=$i http=$code"
  [ "$code" = "200" ] && break
  sleep 2
done

echo
echo "########## 5. 端到端结果 ##########"
echo "--- HTTP 响应内容 ---"
curl -s -m 5 http://127.0.0.1:18888/ 2>&1 | head -10
echo
echo "--- 响应头 ---"
curl -s -m 5 -D - -o /dev/null http://127.0.0.1:18888/ 2>&1 | head -5

echo
echo "--- 容器状态 ---"
docker compose ps --format 'table {{.Name}}\t{{.Status}}' 2>&1

echo
echo "--- nginx 错误日志 ---"
docker logs e2e-nginx 2>&1 | tail -5 | sed 's/^/    /'
echo "--- php 日志 ---"
docker logs e2e-php 2>&1 | tail -3 | sed 's/^/    /'

echo
echo "########## 6. 上传目录写权限测试 ##########"
docker exec e2e-php sh -c 'echo test > /var/www/html/storage/app/public/_wtest && echo WRITE_OK && rm -f /var/www/html/storage/app/public/_wtest' 2>&1
echo "  宿主侧: $(ls -la $WORK/uploads/ 2>/dev/null | head -3)"

echo
echo "########## 7. 清理 ##########"
cd $WORK/stack && docker compose down -v 2>/dev/null | tail -1
'''

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

sftp = c.open_sftp()
with sftp.file('/tmp/e2e.sh', 'w') as f:
    f.write(e2e)
sftp.close()
c.exec_command('docker cp /tmp/e2e.sh jenkins:/tmp/e2e.sh', timeout=60)[1].read()

drv = '''#!/bin/bash
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  /tmp/e2e.sh deploy@10.0.10.14:/tmp/e2e.sh
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  /tmp/_bundle.tar.gz deploy@10.0.10.14:/tmp/_bundle.tar.gz
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  deploy@10.0.10.14 "bash /tmp/e2e.sh"
'''
sftp = c.open_sftp()
with sftp.file('/tmp/e2edrv.sh', 'w') as f:
    f.write(drv)
sftp.close()
c.exec_command('docker cp /tmp/e2edrv.sh jenkins:/tmp/e2edrv.sh', timeout=60)[1].read()

_, o, e = c.exec_command('docker exec jenkins bash /tmp/e2edrv.sh', timeout=1800)
print(o.read().decode('utf-8', 'replace'))
er = e.read().decode('utf-8', 'replace')
if er.strip() and 'Authorized' not in er:
    print('STDERR:', er[:600])
c.close()
