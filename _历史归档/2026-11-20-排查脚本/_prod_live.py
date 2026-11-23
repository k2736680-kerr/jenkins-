import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

script = r'''#!/bin/bash
echo "############### 正式服 10.0.10.14 ###############"
echo
echo "=== 1. 现在跑着什么容器 ==="
docker ps -a --format '{{.Names}} | {{.Status}} | {{.Image}}'
echo
echo "=== 2. 所有 vega 相关镜像 ==="
docker images --format '{{.Repository}}:{{.Tag}} | {{.Size}} | {{.CreatedSince}}' | grep -i vega
echo
echo "=== 3. 有没有在跑的 vega 容器（含宝塔那边的）==="
docker ps --format '{{.Names}}' | grep -i vega || echo "  无 docker vega 容器"
echo
echo "=== 4. 宝塔那边的 vega（宿主直接跑的老版本）==="
ls -ld /www/wwwroot/vega-server 2>/dev/null || echo "  无 /www/wwwroot/vega-server"
if [ -d /www/wwwroot/vega-server ]; then
  echo "  --- 目录内容 ---"
  ls /www/wwwroot/vega-server | head -8
  echo "  --- .env 存在? ---"
  ls -l /www/wwwroot/vega-server/.env 2>/dev/null
  echo "  --- vendor 存在? ---"
  du -sh /www/wwwroot/vega-server/vendor 2>/dev/null || echo "  无 vendor"
  echo "  --- 版本信息 ---"
  cd /www/wwwroot/vega-server 2>/dev/null && git log -1 --oneline 2>/dev/null || echo "  非 git 仓"
fi
echo
echo "=== 5. 宝塔上跑的 php 版本 ==="
php -v 2>/dev/null | head -1 || echo "  无 php"
ls /www/server/php/ 2>/dev/null || echo "  无宝塔 PHP"
echo
echo "=== 6. 宿主上有没有 composer install 过的痕迹 ==="
find /www/wwwroot -maxdepth 2 -name composer.lock -o -name vendor -type d 2>/dev/null | head -5
'''

sftp = c.open_sftp()
with sftp.file('/tmp/prod-inspect.sh', 'w') as f:
    f.write(script)
sftp.close()
c.exec_command('docker cp /tmp/prod-inspect.sh jenkins:/tmp/prod-inspect.sh', timeout=60)[1].read()

drv = '''#!/bin/bash
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  /tmp/prod-inspect.sh deploy@10.0.10.14:/tmp/prod-inspect.sh
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  deploy@10.0.10.14 "bash /tmp/prod-inspect.sh"
'''
sftp = c.open_sftp()
with sftp.file('/tmp/prod-inspect-drv.sh', 'w') as f:
    f.write(drv)
sftp.close()
c.exec_command('docker cp /tmp/prod-inspect-drv.sh jenkins:/tmp/prod-inspect-drv.sh', timeout=60)[1].read()

_, o, e = c.exec_command('docker exec jenkins bash /tmp/prod-inspect-drv.sh', timeout=300)
print(o.read().decode('utf-8', 'replace'))
er = e.read().decode('utf-8', 'replace')
if er.strip() and 'Authorized' not in er:
    print('STDERR:', er[:400])
c.close()
