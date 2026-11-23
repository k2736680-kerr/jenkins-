import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

# 1. 拷进 jenkins 容器
_, o, _ = c.exec_command('docker cp /tmp/vega-src.tar.gz jenkins:/tmp/vega-src.tar.gz && echo COPIED', timeout=180)
print('拷贝源码包:', o.read().decode('utf-8', 'replace').strip())

# 2. 准备构建脚本
build = r'''#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/$(id -u)
export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock
set -o pipefail

REG=moyoung-cn-guangzhou.cr.volces.com
BASE=$REG/service/php-runtime:8.2-fpm-arm64
SHA=b3c3ab6
BUILDNO=r1
OUT=$REG/service/vega-server:${SHA}-${BUILDNO}-arm64
WORK=/tmp/vega-real

echo "########## 1. 解包业务代码 ##########"
rm -rf $WORK && mkdir -p $WORK
cd $WORK || exit 1
tar xzf /tmp/vega-src.tar.gz
echo "  文件数: $(find . -type f | wc -l)"
echo "  docker/8.2-fpm: $(ls docker/8.2-fpm/ 2>/dev/null | wc -l) 个文件"
echo "  composer.json: $(stat -c %s composer.json 2>/dev/null) B"
echo "  public/index.php: $(stat -c %s public/index.php 2>/dev/null) B"

echo
echo "########## 2. 确认 .dockerignore ##########"
cat .dockerignore | head -20

echo
echo "########## 3. 构建 ##########"
date '+%H:%M:%S start'
docker build \
  --build-arg RUNTIME_IMAGE=$BASE \
  --build-arg HTTP_PROXY=http://10.0.30.155:17887 \
  --build-arg HTTPS_PROXY=http://10.0.30.155:17887 \
  -f docker/8.2-fpm/Dockerfile \
  -t $OUT \
  . 2>&1 | tail -50
RC=${PIPESTATUS[0]}
date '+%H:%M:%S end'
echo "BUILD_RC=$RC"

echo
echo "########## 4. 结果 ##########"
if [ $RC -eq 0 ]; then
  docker images --format "{{.Repository}}:{{.Tag}} | {{.Size}}" | grep vega-server
else
  echo "构建失败"
fi
'''

sftp = c.open_sftp()
with sftp.file('/tmp/buildreal.sh', 'w') as f:
    f.write(build)
sftp.close()
c.exec_command('docker cp /tmp/buildreal.sh jenkins:/tmp/buildreal.sh', timeout=60)[1].read()

drv = '''#!/bin/bash
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  /tmp/buildreal.sh deploy@10.0.10.14:/tmp/buildreal.sh
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  /tmp/vega-src.tar.gz deploy@10.0.10.14:/tmp/vega-src.tar.gz
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  deploy@10.0.10.14 "bash /tmp/buildreal.sh"
'''
sftp = c.open_sftp()
with sftp.file('/tmp/buildreal-drv.sh', 'w') as f:
    f.write(drv)
sftp.close()
c.exec_command('docker cp /tmp/buildreal-drv.sh jenkins:/tmp/buildreal-drv.sh', timeout=60)[1].read()

_, o, e = c.exec_command('docker exec jenkins bash /tmp/buildreal-drv.sh', timeout=2400)
print(o.read().decode('utf-8', 'replace'))
er = e.read().decode('utf-8', 'replace')
if er.strip() and 'Authorized' not in er:
    print('STDERR:', er[:600])
c.close()
