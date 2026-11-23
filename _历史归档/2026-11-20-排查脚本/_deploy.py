import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

deploy = r'''#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/$(id -u)
export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock
set -o pipefail

REG=moyoung-cn-guangzhou.cr.volces.com
IMG=$REG/service/vega-server:b3c3ab6-r10-arm64
STACK=/data/stacks/vega-server
VH=/data/volumes/vega-server
LG=/data/logs/vega-server

echo "########## 1. 准备目录 ##########"
mkdir -p $VH/framework/cache $VH/framework/sessions $VH/framework/views \
         $VH/bootstrap-cache $VH/app-uploads \
         $LG/app $LG/nginx
ls -ld $VH $LG

echo
echo "########## 2. .env 现状 ##########"
ls -l $STACK/.env
echo "--- 关键配置 ---"
grep -E "^(APP_ENV|APP_DEBUG|DB_HOST|DB_DATABASE|APP_URL|ATRIA_ENABLE)" $STACK/.env 2>/dev/null | head -8

echo
echo "########## 3. 生成 compose ##########"
cat > $STACK/docker-compose.yaml <<YAML
# 本文件由部署脚本生成，手改请写 docker-compose.override.yaml
services:
  php:
    image: $IMG
    container_name: vega-server-php
    entrypoint: ["/usr/local/bin/start-php-fpm"]
    user: "0:0"
    working_dir: /var/www/html
    environment:
      HTTP_PROXY: ""
      HTTPS_PROXY: ""
      http_proxy: ""
      https_proxy: ""
      NO_PROXY: "localhost,127.0.0.1,10.0.0.0/8,172.16.0.0/12,192.168.0.0/16,.moyoung.com,.volces.com,host.docker.internal,php,nginx"
      no_proxy: "localhost,127.0.0.1,10.0.0.0/8,172.16.0.0/12,192.168.0.0/16,.moyoung.com,.volces.com,host.docker.internal,php,nginx"
    volumes:
      - $STACK/.env:/run/config/app.env:ro
      - $VH/framework:/var/www/html/storage/framework
      - $VH/bootstrap-cache:/var/www/html/bootstrap/cache
      - $VH/app-uploads:/var/www/html/storage/app
      - $LG/app:/var/www/html/storage/logs
    extra_hosts:
      - "host.docker.internal:10.0.10.14"
    networks: [app-net]
    restart: unless-stopped
    logging:
      driver: json-file
      options: {max-size: "50m", max-file: "5"}
  nginx:
    image: $IMG
    container_name: vega-server-nginx
    entrypoint: ["/usr/local/bin/start-nginx"]
    user: "0:0"
    ports: ["19999:80"]
    environment:
      HTTP_PROXY: ""
      HTTPS_PROXY: ""
      http_proxy: ""
      https_proxy: ""
    volumes:
      - $LG/nginx:/data/logs/nginx
      - $VH/app-uploads:/var/www/html/storage/app:ro
    depends_on: [php]
    networks: [app-net]
    restart: unless-stopped
    logging:
      driver: json-file
      options: {max-size: "50m", max-file: "5"}
networks:
  app-net:
    driver: bridge
YAML
echo "  compose 已生成"

echo
echo "########## 4. 起容器 ##########"
cd $STACK
docker compose down --remove-orphans 2>/dev/null | tail -1
docker compose up -d 2>&1 | tail -6

echo
echo "########## 5. 等待就绪 ##########"
for i in $(seq 1 30); do
  code=$(curl -s -m 4 -o /dev/null -w '%{http_code}' -H "Host: 10.0.10.14" http://127.0.0.1:19999/admin/auth/login 2>/dev/null)
  echo "  poll=$i http=$code"
  case "$code" in 200|301|302) break ;; esac
  sleep 3
done

echo
echo "########## 6. 结果 ##########"
echo "--- 容器 ---"
docker compose ps --format 'table {{.Name}}\t{{.Status}}' 2>&1
echo
echo "--- 页面 ---"
curl -s -m 6 -o /tmp/page.html -w "  code=%{http_code} size=%{size_download}\n" http://127.0.0.1:19999/admin/auth/login 2>&1
grep -o '<title>[^<]*</title>' /tmp/page.html 2>/dev/null | head -1
echo
echo "--- 首页 ---"
curl -s -m 6 -o /dev/null -w "  root=%{http_code}\n" http://127.0.0.1:19999/ 2>&1
echo
echo "--- php 日志 ---"
docker logs vega-server-php 2>&1 | tail -6
echo "--- nginx 日志 ---"
docker logs vega-server-nginx 2>&1 | tail -5
echo "--- 应用日志 ---"
ls -la $LG/app/ 2>/dev/null | head -5
'''

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

sftp = c.open_sftp()
with sftp.file('/tmp/deploy.sh', 'w') as f:
    f.write(deploy)
sftp.close()
c.exec_command('docker cp /tmp/deploy.sh jenkins:/tmp/deploy.sh', timeout=60)[1].read()

drv = '''#!/bin/bash
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  /tmp/deploy.sh deploy@10.0.10.14:/tmp/deploy.sh
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  deploy@10.0.10.14 "bash /tmp/deploy.sh"
'''
sftp = c.open_sftp()
with sftp.file('/tmp/deploydrv.sh', 'w') as f:
    f.write(drv)
sftp.close()
c.exec_command('docker cp /tmp/deploydrv.sh jenkins:/tmp/deploydrv.sh', timeout=60)[1].read()

_, o, e = c.exec_command('docker exec jenkins bash /tmp/deploydrv.sh', timeout=900)
print(o.read().decode('utf-8', 'replace'))
er = e.read().decode('utf-8', 'replace')
if er.strip() and 'Authorized' not in er:
    print('STDERR:', er[:400])
c.close()
