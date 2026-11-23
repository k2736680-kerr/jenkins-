import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

rebuild = r'''#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/$(id -u)
export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock
set -o pipefail

REG=moyoung-cn-guangzhou.cr.volces.com
BASE=$REG/service/php-runtime:8.2-fpm-arm64
OUT=$REG/service/vega-server:b3c3ab6-r11-arm64
WORK=/tmp/vega-real

cd $WORK || exit 1
rm -f docker/8.2-fpm/Dockerfile docker/8.2-fpm/default.conf
tar xzf /tmp/_bundle.tar.gz -C docker/8.2-fpm/
echo "  default.conf HTTP_HOST: $(grep -c 'HTTP_HOST' docker/8.2-fpm/default.conf)"

echo
echo "=== 重建镜像 ==="
date '+%H:%M:%S start'
docker build \
  --build-arg RUNTIME_IMAGE=$BASE \
  -f docker/8.2-fpm/Dockerfile \
  -t $OUT \
  . > /tmp/build11.log 2>&1
RC=$?
date '+%H:%M:%S end'
echo "RC=$RC"
[ $RC -ne 0 ] && tail -15 /tmp/build11.log

echo
echo "=== 用新镜像部署 ==="
STACK=/data/stacks/vega-server
VH=/data/volumes/vega-server
LG=/data/logs/vega-server

sed -i "s|vega-server:b3c3ab6-r10-arm64|vega-server:b3c3ab6-r11-arm64|g" $STACK/docker-compose.yaml
grep -c "r11-arm64" $STACK/docker-compose.yaml

cd $STACK
docker compose up -d 2>&1 | tail -5

echo
echo "=== 等待 ==="
for i in $(seq 1 20); do
  code=$(curl -s -m 4 -o /dev/null -w '%{http_code}' http://127.0.0.1:19999/admin/auth/login 2>/dev/null)
  echo "  poll=$i http=$code"
  [ "$code" = "200" ] && break
  sleep 2
done

echo
echo "=== 关键：验证资源 URL ==="
curl -s -m 8 http://127.0.0.1:19999/admin/auth/login > /tmp/p2.html
echo "--- CSS 引用 ---"
grep -oE 'href="[^"]*\.css[^"]*"' /tmp/p2.html | head -3

echo
echo "=== 用真实 Host 头测 ==="
code=$(curl -s -m 5 -o /dev/null -w '%{http_code}' -H "Host: 10.0.10.14:19999" http://127.0.0.1:19999/admin/auth/login)
echo "  带 Host 头: $code"
curl -s -m 8 -H "Host: 10.0.10.14:19999" http://127.0.0.1:19999/admin/auth/login > /tmp/p3.html
echo "--- 带 Host 时的 CSS 引用 ---"
grep -oE 'href="[^"]*\.css[^"]*"' /tmp/p3.html | head -3

echo
echo "=== 静态资源实际请求 ==="
CSS=$(grep -oE 'href="http://[^"]*\.css[^"]*"' /tmp/p3.html | head -1 | sed 's/href="//;s/"//')
echo "  URL: $CSS"
P=$(echo "$CSS" | sed 's|^https\?://[^/]*||;s|?.*||')
echo "  路径: $P"
curl -s -m 5 -o /dev/null -w "  http=%{http_code} size=%{size_download} type=%{content_type}\n" "http://127.0.0.1:19999$P"
'''

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

sftp = c.open_sftp()
with sftp.file('/tmp/rb11.sh', 'w') as f:
    f.write(rebuild)
sftp.close()
c.exec_command('docker cp /tmp/rb11.sh jenkins:/tmp/rb11.sh', timeout=60)[1].read()

drv = '''#!/bin/bash
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  /tmp/rb11.sh deploy@10.0.10.14:/tmp/rb11.sh
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  deploy@10.0.10.14 "bash /tmp/rb11.sh"
'''
sftp = c.open_sftp()
with sftp.file('/tmp/rb11drv.sh', 'w') as f:
    f.write(drv)
sftp.close()
c.exec_command('docker cp /tmp/rb11drv.sh jenkins:/tmp/rb11drv.sh', timeout=60)[1].read()

_, o, e = c.exec_command('docker exec jenkins bash /tmp/rb11drv.sh', timeout=1200)
print(o.read().decode('utf-8', 'replace'))
er = e.read().decode('utf-8', 'replace')
if er.strip() and 'Authorized' not in er:
    print('STDERR:', er[:400])
c.close()
