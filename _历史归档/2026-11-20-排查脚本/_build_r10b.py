import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

build = r'''#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/$(id -u)
export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock
set -o pipefail

REG=moyoung-cn-guangzhou.cr.volces.com
BASE=$REG/service/php-runtime:8.2-fpm-arm64
OUT=$REG/service/vega-server:b3c3ab6-r10-arm64
WORK=/tmp/vega-real

echo "########## 1. 清空并解包 ##########"
rm -rf $WORK && mkdir -p $WORK
cd $WORK || exit 1
tar xzf /tmp/vega-src.tar.gz

echo "  --- 解包后 Dockerfile 是否含 ignore 参数 ---"
echo "  $(grep -c 'ignore-platform-req=php' docker/8.2-fpm/Dockerfile)"

echo
echo "########## 2. 用最新 bundle 覆盖 docker 文件 ##########"
tar xzf /tmp/_bundle.tar.gz -C docker/8.2-fpm/
echo "  --- 覆盖后 ---"
echo "  $(grep -c 'ignore-platform-req=php' docker/8.2-fpm/Dockerfile)"
echo "  --- 确认参数字段 ---"
grep -A2 "composer install" docker/8.2-fpm/Dockerfile | head -8

echo
echo "########## 3. 构建 ##########"
date '+%H:%M:%S start'
docker build \
  --build-arg RUNTIME_IMAGE=$BASE \
  -f docker/8.2-fpm/Dockerfile \
  -t $OUT \
  . > /tmp/build.log 2>&1
RC=$?
date '+%H:%M:%S end'
echo "BUILD_RC=$RC"

if [ $RC -ne 0 ]; then
  echo "=== 失败日志 ==="
  tail -35 /tmp/build.log
else
  echo "=== 成功 ==="
  tail -12 /tmp/build.log
  docker images --format "{{.Repository}}:{{.Tag}} | {{.Size}}" | grep vega-server
fi
'''

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

sftp = c.open_sftp()
with sftp.file('/tmp/breal2.sh', 'w') as f:
    f.write(build)
sftp.close()
c.exec_command('docker cp /tmp/breal2.sh jenkins:/tmp/breal2.sh', timeout=60)[1].read()

drv = '''#!/bin/bash
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  /tmp/breal2.sh deploy@10.0.10.14:/tmp/breal2.sh
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  deploy@10.0.10.14 "bash /tmp/breal2.sh"
'''
sftp = c.open_sftp()
with sftp.file('/tmp/breal2drv.sh', 'w') as f:
    f.write(drv)
sftp.close()
c.exec_command('docker cp /tmp/breal2drv.sh jenkins:/tmp/breal2drv.sh', timeout=60)[1].read()

_, o, e = c.exec_command('docker exec jenkins bash /tmp/breal2drv.sh', timeout=2400)
print(o.read().decode('utf-8', 'replace'))
er = e.read().decode('utf-8', 'replace')
if er.strip() and 'Authorized' not in er:
    print('STDERR:', er[:500])
c.close()
