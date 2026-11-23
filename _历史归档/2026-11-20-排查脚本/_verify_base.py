import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

verify = '''#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/$(id -u)
export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock

IMG=moyoung-cn-guangzhou.cr.volces.com/service/php-runtime:8.2-fpm-arm64

echo "########## 1. 基本信息 ##########"
docker inspect $IMG --format 'Arch={{.Architecture}} OS={{.Os}} Size={{.Size}} Created={{.Created}}'

echo
echo "########## 2. 内容指纹（必须与仓库一致）##########"
echo "  期望 config: sha256:bea40a2831bee81ed1f3936841de77cf27adea6ab60bbbcc3fe4b3a99d8d2709"
echo "  实际 config: $(docker inspect $IMG --format '{{.Id}}')"

echo
echo "########## 3. PHP 版本 ##########"
docker run --rm --platform linux/arm64 --entrypoint php $IMG -v 2>&1 | head -2

echo
echo "########## 4. 关键扩展 ##########"
for ext in grpc redis imagick zip intl gd bcmath soap pdo_mysql pdo_pgsql; do
  if docker run --rm --platform linux/arm64 --entrypoint php $IMG -m 2>/dev/null | grep -qi "^${ext}$"; then
    echo "  OK  $ext"
  else
    echo "  缺  $ext"
  fi
done
echo "  opcache: $(docker run --rm --platform linux/arm64 --entrypoint php $IMG -m 2>/dev/null | grep -i opcache | head -1)"

echo
echo "########## 5. composer / git / unzip ##########"
docker run --rm --platform linux/arm64 --entrypoint sh $IMG -c '
  echo "  composer: $(composer --version 2>/dev/null | head -1 || echo MISSING)"
  echo "  git     : $(git --version 2>/dev/null || echo MISSING)"
  echo "  unzip   : $(command -v unzip || echo MISSING)"
  echo "  php-fpm : $(command -v php-fpm || echo MISSING)"
  echo "  nginx   : $(command -v nginx || echo MISSING（预期没有）)"
' 2>&1

echo
echo "########## 6. 代理残留检查（必须为空）##########"
docker run --rm --platform linux/arm64 --entrypoint sh $IMG -c 'env | grep -i proxy || echo "  无代理残留"' 2>&1

echo
echo "########## 7. 有没有业务代码（必须没有）##########"
docker run --rm --platform linux/arm64 --entrypoint sh $IMG -c 'ls /var/www/html 2>/dev/null | head -5; echo "(空=正确)"' 2>&1
'''

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

sftp = c.open_sftp()
with sftp.file('/tmp/vfy.sh', 'w') as f:
    f.write(verify)
sftp.close()
c.exec_command('docker cp /tmp/vfy.sh jenkins:/tmp/vfy.sh', timeout=60)[1].read()

drv = '''#!/bin/bash
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  /tmp/vfy.sh deploy@10.0.10.14:/tmp/vfy.sh
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  deploy@10.0.10.14 "bash /tmp/vfy.sh"
'''
sftp = c.open_sftp()
with sftp.file('/tmp/vfydrv.sh', 'w') as f:
    f.write(drv)
sftp.close()
c.exec_command('docker cp /tmp/vfydrv.sh jenkins:/tmp/vfydrv.sh', timeout=60)[1].read()

_, o, e = c.exec_command('docker exec jenkins bash /tmp/vfydrv.sh', timeout=400)
print(o.read().decode('utf-8', 'replace'))
er = e.read().decode('utf-8', 'replace')
if er.strip() and 'Authorized' not in er:
    print('STDERR:', er[:400])
c.close()
