import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

vfy = '''#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/$(id -u)
export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock

IMG=moyoung-cn-guangzhou.cr.volces.com/service/vega-server:r6-test

echo "########## 1. 镜像信息 ##########"
docker inspect $IMG --format 'Arch={{.Architecture}} Size={{.Size}}'
echo "--- 用的是哪个基础镜像 ---"
docker history $IMG --format '{{.CreatedBy}}' --no-trunc 2>/dev/null | grep -i "FROM\\|php-runtime" | head -3
docker inspect $IMG --format '{{json .Config.Labels}}' 2>/dev/null

echo
echo "########## 2. 关键文件是否都在 ##########"
docker run --rm --entrypoint sh $IMG -c '
  echo "nginx      : $(command -v nginx || echo MISSING)"
  echo "php-fpm    : $(command -v php-fpm || echo MISSING)"
  echo "composer   : $(command -v composer || echo MISSING)"
  echo "start-fpm  : $(ls -l /usr/local/bin/start-php-fpm 2>/dev/null | head -1 || echo MISSING)"
  echo "start-nginx: $(ls -l /usr/local/bin/start-nginx 2>/dev/null | head -1 || echo MISSING)"
  echo "nginx.conf : $(ls -l /etc/nginx/nginx.conf 2>/dev/null || echo MISSING)"
  echo "default.conf: $(ls -l /etc/nginx/conf.d/default.conf 2>/dev/null || echo MISSING)"
  echo "fpm pool   : $(ls -l /usr/local/etc/php-fpm.d/zz-app.conf 2>/dev/null || echo MISSING)"
  echo "public/storage: $(ls -l /var/www/html/public/storage 2>/dev/null || echo MISSING)"
' 2>&1

echo
echo "########## 3. 配置语法检查 ##########"
docker run --rm --entrypoint sh $IMG -c '
  echo "--- nginx -t ---"
  nginx -t 2>&1 | head -5
  echo "--- php-fpm -t ---"
  php-fpm -t 2>&1 | head -5
' 2>&1

echo
echo "########## 4. 能否起 php-fpm（5秒）##########"
docker run -d --rm --name t-fpm --entrypoint /usr/local/bin/start-php-fpm $IMG 2>&1 | head -2
sleep 5
echo "--- 状态 ---"
docker ps --filter name=t-fpm --format '{{.Names}} | {{.Status}}' 2>&1
echo "--- 日志 ---"
docker logs t-fpm 2>&1 | tail -8
echo "--- FPM 进程 ---"
docker exec t-fpm pgrep -f "php-fpm: master" >/dev/null 2>&1 && echo "  FPM MASTER 在跑" || echo "  FPM 未启动"
docker rm -f t-fpm >/dev/null 2>&1

echo
echo "########## 5. 能否起 nginx（5秒）##########"
docker run -d --rm --name t-ngx -p 18888:80 --entrypoint /usr/local/bin/start-nginx $IMG 2>&1 | head -2
sleep 5
echo "--- 状态 ---"
docker ps --filter name=t-ngx --format '{{.Names}} | {{.Status}}' 2>&1
echo "--- 日志 ---"
docker logs t-ngx 2>&1 | tail -8
echo "--- HTTP 探测 ---"
curl -s -m 5 -o /dev/null -w "  http=%{http_code}\\n" http://127.0.0.1:18888/ 2>&1
docker rm -f t-ngx >/dev/null 2>&1
'''

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

sftp = c.open_sftp()
with sftp.file('/tmp/vfy2.sh', 'w') as f:
    f.write(vfy)
sftp.close()
c.exec_command('docker cp /tmp/vfy2.sh jenkins:/tmp/vfy2.sh', timeout=60)[1].read()

drv = '''#!/bin/bash
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  /tmp/vfy2.sh deploy@10.0.10.14:/tmp/vfy2.sh
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  deploy@10.0.10.14 "bash /tmp/vfy2.sh"
'''
sftp = c.open_sftp()
with sftp.file('/tmp/vfy2drv.sh', 'w') as f:
    f.write(drv)
sftp.close()
c.exec_command('docker cp /tmp/vfy2drv.sh jenkins:/tmp/vfy2drv.sh', timeout=60)[1].read()

_, o, e = c.exec_command('docker exec jenkins bash /tmp/vfy2drv.sh', timeout=400)
print(o.read().decode('utf-8', 'replace'))
er = e.read().decode('utf-8', 'replace')
if er.strip() and 'Authorized' not in er:
    print('STDERR:', er[:400])
c.close()
