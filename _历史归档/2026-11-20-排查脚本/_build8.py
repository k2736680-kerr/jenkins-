import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

build = '''#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/$(id -u)
export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock
set -o pipefail

REG=moyoung-cn-guangzhou.cr.volces.com
BASE=$REG/service/php-runtime:8.2-fpm-arm64
OUT=$REG/service/vega-server:r8-test
WORK=/tmp/vega-build

echo "########## 准备（强制清空）##########"
docker rmi -f $OUT 2>/dev/null | tail -1
rm -rf $WORK && mkdir -p $WORK/docker/8.2
cd $WORK || exit 1
tar xzf /tmp/_bundle.tar.gz -C docker/8.2/
mv docker/8.2/.dockerignore . 2>/dev/null || true

echo "--- 确认 Dockerfile 第一行 ---"
grep -n "RUNTIME_IMAGE\\|^FROM" docker/8.2/Dockerfile | head -3
echo "--- 确认 start-nginx 无强制校验 ---"
grep -c "^nginx -t" docker/8.2/start-nginx || echo "0（正确）"

cat > composer.json <<'JSON'
{"name":"moyoung/vega-server-test","require":{"php":"^8.1"}}
JSON
echo '{}' > composer.lock
mkdir -p public bootstrap storage/framework/cache storage/framework/sessions \\
         storage/framework/views storage/logs storage/app/public
echo '<?php echo "vega-ok";' > public/index.php
echo '<?php' > artisan
echo '<?php' > bootstrap/app.php

echo
echo "########## 构建 ##########"
date '+%H:%M:%S start'
docker build --no-cache \\
  --build-arg RUNTIME_IMAGE=$BASE \\
  -f docker/8.2/Dockerfile \\
  -t $OUT \\
  . 2>&1 | grep -E "^Step 1/|Warning|Successfully|ERROR|RUNTIME" | head -12
echo "BUILD_RC=${PIPESTATUS[0]}"
date '+%H:%M:%S end'

echo
echo "########## 验证 1：FROM 是否用的广州 ##########"
docker history $OUT --format '{{.CreatedBy}}' --no-trunc 2>/dev/null | tail -3 | grep -o "php-runtime:[a-z0-9.-]*" | head -2 || echo "无法读取"
docker inspect $OUT --format 'Size={{.Size}} Arch={{.Architecture}}'

echo
echo "########## 验证 2：nginx 单独启动 ##########"
docker rm -f t-ngx 2>/dev/null
docker run -d --name t-ngx -p 18888:80 --entrypoint /usr/local/bin/start-nginx $OUT >/dev/null 2>&1
sleep 12
echo "  状态: $(docker inspect -f '{{.State.Status}}' t-ngx 2>/dev/null)"
echo "  重启: $(docker inspect -f '{{.RestartCount}}' t-ngx 2>/dev/null)"
echo "  HTTP: $(curl -s -m 5 -o /dev/null -w '%{http_code}' http://127.0.0.1:18888/ 2>&1)"
echo "  进程: $(docker exec t-ngx sh -c 'ps ax 2>/dev/null | grep -c "[n]ginx"' 2>/dev/null || echo 0)"
echo "  日志:"
docker logs t-ngx 2>&1 | tail -5 | sed 's/^/    /'
docker rm -f t-ngx >/dev/null 2>&1

echo
echo "########## 验证 3：php-fpm 单独启动 ##########"
docker rm -f t-fpm 2>/dev/null
docker run -d --name t-fpm --entrypoint /usr/local/bin/start-php-fpm $OUT >/dev/null 2>&1
sleep 6
echo "  状态: $(docker inspect -f '{{.State.Status}}' t-fpm 2>/dev/null)"
echo "  9000: $(docker exec t-fpm sh -c 'ss -ln 2>/dev/null | grep -c ":9000"' 2>/dev/null || echo '?')"
docker logs t-fpm 2>&1 | grep -E "ready|running|ERROR" | tail -3 | sed 's/^/    /'
docker rm -f t-fpm >/dev/null 2>&1
'''

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

sftp = c.open_sftp()
with sftp.file('/tmp/build8.sh', 'w') as f:
    f.write(build)
sftp.close()
c.exec_command('docker cp /tmp/build8.sh jenkins:/tmp/build8.sh', timeout=60)[1].read()

drv = '''#!/bin/bash
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  /tmp/build8.sh deploy@10.0.10.14:/tmp/build8.sh
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  /tmp/_bundle.tar.gz deploy@10.0.10.14:/tmp/_bundle.tar.gz
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  deploy@10.0.10.14 "bash /tmp/build8.sh"
'''
sftp = c.open_sftp()
with sftp.file('/tmp/build8drv.sh', 'w') as f:
    f.write(drv)
sftp.close()
c.exec_command('docker cp /tmp/build8drv.sh jenkins:/tmp/build8drv.sh', timeout=60)[1].read()

_, o, e = c.exec_command('docker exec jenkins bash /tmp/build8drv.sh', timeout=1800)
print(o.read().decode('utf-8', 'replace'))
er = e.read().decode('utf-8', 'replace')
if er.strip() and 'Authorized' not in er:
    print('STDERR:', er[:600])
c.close()
