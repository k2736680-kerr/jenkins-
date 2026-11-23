import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

build = '''#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/$(id -u)
export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock
set -o pipefail

REG_GZ=moyoung-cn-guangzhou.cr.volces.com
BASE=$REG_GZ/service/php-runtime:8.2-fpm-arm64
OUT=$REG_GZ/service/vega-server:r6-test
WORK=/tmp/vega-build

echo "########## 1. 解包 ##########"
rm -rf $WORK && mkdir -p $WORK/docker/8.2
cd $WORK || exit 1
tar xzf /tmp/_bundle.tar.gz -C docker/8.2/ 2>&1 | head -3
# .dockerignore 要在仓根
mv docker/8.2/.dockerignore . 2>/dev/null
cp docker/8.2/.dockerignore . 2>/dev/null || true
echo "--- 文件 ---"
ls -la $WORK
echo "--- docker/8.2 ---"
ls -la $WORK/docker/8.2

echo
echo "########## 2. 造最小业务代码骨架 ##########"
# 真实业务仓在 155 上，这里先用最小 composer.json 验证 Dockerfile 逻辑
cat > composer.json <<'JSON'
{
    "name": "moyoung/vega-server-test",
    "type": "project",
    "require": {
        "php": "^8.1"
    }
}
JSON
echo '{}' > composer.lock
mkdir -p public bootstrap storage/framework/cache storage/framework/sessions \\
         storage/framework/views storage/logs storage/app/public
echo '<?php echo "ok";' > public/index.php
echo '<?php' > artisan
echo '<?php' > bootstrap/app.php

echo
echo "########## 3. 开始构建 ##########"
date '+%H:%M:%S start'
docker build \\
  --build-arg RUNTIME_IMAGE=$BASE \\
  --build-arg HTTP_PROXY= \\
  --build-arg HTTPS_PROXY= \\
  -f docker/8.2/Dockerfile \\
  -t $OUT \\
  . 2>&1 | tail -40
RC=$?
echo "BUILD_RC=$RC"
date '+%H:%M:%S end'

echo
echo "########## 4. 结果 ##########"
docker images --format "{{.Repository}}:{{.Tag}} | {{.Size}} | {{.ID}}" | grep vega-server || echo "构建失败"
'''

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

sftp = c.open_sftp()
with sftp.file('/tmp/build-app.sh', 'w') as f:
    f.write(build)
sftp.close()
c.exec_command('docker cp /tmp/build-app.sh jenkins:/tmp/build-app.sh', timeout=60)[1].read()

drv = '''#!/bin/bash
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  /tmp/build-app.sh deploy@10.0.10.14:/tmp/build-app.sh
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  /tmp/_bundle.tar.gz deploy@10.0.10.14:/tmp/_bundle.tar.gz
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  deploy@10.0.10.14 "bash /tmp/build-app.sh"
'''
sftp = c.open_sftp()
with sftp.file('/tmp/build-drv.sh', 'w') as f:
    f.write(drv)
sftp.close()
c.exec_command('docker cp /tmp/build-drv.sh jenkins:/tmp/build-drv.sh', timeout=60)[1].read()

_, o, e = c.exec_command('docker exec jenkins bash /tmp/build-drv.sh', timeout=1800)
print(o.read().decode('utf-8', 'replace'))
er = e.read().decode('utf-8', 'replace')
if er.strip() and 'Authorized' not in er:
    print('STDERR:', er[:600])
c.close()
