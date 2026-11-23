import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

build = '''#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/$(id -u)
export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock
set -o pipefail

REG=moyoung-cn-guangzhou.cr.volces.com
BASE=$REG/service/php-runtime:8.2-fpm-arm64
OUT=$REG/service/vega-server:r7-test
WORK=/tmp/vega-build

echo "########## 准备 ##########"
rm -rf $WORK && mkdir -p $WORK/docker/8.2
cd $WORK || exit 1
tar xzf /tmp/_bundle.tar.gz -C docker/8.2/
mv docker/8.2/.dockerignore . 2>/dev/null || true

# 最小骨架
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
echo "########## 开始构建 ##########"
date '+%H:%M:%S start'
docker build \\
  --build-arg RUNTIME_IMAGE=$BASE \\
  -f docker/8.2/Dockerfile \\
  -t $OUT \\
  . 2>&1 | grep -E "RUNTIME_IMAGE|FROM|Step|Successfully|BUILD|Warning|ERROR" | tail -30
RC=${PIPESTATUS[0]}
echo "BUILD_RC=$RC"
date '+%H:%M:%S end'

echo
echo "########## 镜像 ##########"
docker images --format "{{.Repository}}:{{.Tag}} | {{.Size}}" | grep vega-server

echo
echo "########## 验证：nginx 能否单独起 ##########"
docker rm -f t-ngx 2>/dev/null
CID=$(docker run -d --name t-ngx -p 18888:80 --entrypoint /usr/local/bin/start-nginx $OUT 2>&1 | head -1)
echo "  容器: $CID"
sleep 10
echo "  状态: $(docker inspect -f '{{.State.Status}}' t-ngx 2>/dev/null)"
echo "  进程: $(docker exec t-ngx pgrep -c nginx 2>/dev/null || echo 0) 个 nginx 进程"
echo "  HTTP: $(curl -s -m 5 -o /dev/null -w '%{http_code}' http://127.0.0.1:18888/ 2>&1)"
echo "  日志:"
docker logs t-ngx 2>&1 | tail -6 | sed 's/^/    /'
docker rm -f t-ngx >/dev/null 2>&1

echo
echo "########## 验证：php-fpm 能否起 ##########"
docker rm -f t-fpm 2>/dev/null
docker run -d --name t-fpm --entrypoint /usr/local/bin/start-php-fpm $OUT >/dev/null 2>&1
sleep 6
echo "  状态: $(docker inspect -f '{{.State.Status}}' t-fpm 2>/dev/null)"
echo "  FPM : $(docker exec t-fpm sh -c 'ps aux 2>/dev/null | grep -c "[p]hp-fpm" || pgrep -c php-fpm || echo 0') 个进程"
echo "  端口: $(docker exec t-fpm sh -c 'netstat -ln 2>/dev/null | grep 9000 || ss -ln 2>/dev/null | grep 9000 || echo "检查失败"')"
echo "  日志:"
docker logs t-fpm 2>&1 | tail -5 | sed 's/^/    /'
docker rm -f t-fpm >/dev/null 2>&1
'''

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

sftp = c.open_sftp()
with sftp.file('/tmp/build7.sh', 'w') as f:
    f.write(build)
sftp.close()
c.exec_command('docker cp /tmp/build7.sh jenkins:/tmp/build7.sh', timeout=60)[1].read()

drv = '''#!/bin/bash
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  /tmp/build7.sh deploy@10.0.10.14:/tmp/build7.sh
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  /tmp/_bundle.tar.gz deploy@10.0.10.14:/tmp/_bundle.tar.gz
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  deploy@10.0.10.14 "bash /tmp/build7.sh"
'''
sftp = c.open_sftp()
with sftp.file('/tmp/build7drv.sh', 'w') as f:
    f.write(drv)
sftp.close()
c.exec_command('docker cp /tmp/build7drv.sh jenkins:/tmp/build7drv.sh', timeout=60)[1].read()

_, o, e = c.exec_command('docker exec jenkins bash /tmp/build7drv.sh', timeout=1800)
print(o.read().decode('utf-8', 'replace'))
er = e.read().decode('utf-8', 'replace')
if er.strip() and 'Authorized' not in er:
    print('STDERR:', er[:600])
c.close()
