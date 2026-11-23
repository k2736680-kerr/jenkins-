import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

script = r'''#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/$(id -u)
export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock
set -o pipefail

STACK=/data/stacks/vega-server
VH=/data/volumes/vega-server
LG=/data/logs/vega-server
IMG=moyoung-cn-guangzhou.cr.volces.com/service/vega-server:b3c3ab6-r11-arm64

echo "########## 1. 重新生成 compose（加 uploads 挂载）##########"
cp -p $STACK/docker-compose.yaml $STACK/.archive-compose-$(date +%H%M%S).yaml 2>/dev/null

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
      # ★ 用户上传的图片（public_path(\"uploads\")），7.3GB
      - $VH/uploads:/var/www/html/public/uploads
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
      # ★ nginx 直出上传的图片
      - $VH/uploads:/var/www/html/public/uploads:ro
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
echo "  已生成，挂载数: $(grep -c '      - ' $STACK/docker-compose.yaml)"

echo
echo "########## 2. 重建容器 ##########"
cd $STACK
docker compose up -d --force-recreate 2>&1 | tail -6

echo
echo "########## 3. 等待就绪 ##########"
for i in $(seq 1 20); do
  code=$(curl -s -m 4 -o /dev/null -w '%{http_code}' http://127.0.0.1:19999/admin/auth/login 2>/dev/null)
  echo "  poll=$i http=$code"
  [ "$code" = "200" ] && break
  sleep 2
done

echo
echo "########## 4. 验证挂载 ##########"
echo "--- 容器内能看到 uploads 吗 ---"
docker exec vega-server-php sh -c 'ls /var/www/html/public/uploads/ | head -5; echo "文件数: $(find /var/www/html/public/uploads -type f | wc -l)"'

echo
echo "########## 5. 验证图片可访问 ##########"
echo "--- 找一个真实图片 ---"
IMG_PATH=$(find $VH/uploads/vega-project/451 -name "*.png" -type f 2>/dev/null | head -1 | sed "s|$VH/uploads||")
echo "  路径: $IMG_PATH"
if [ -n "$IMG_PATH" ]; then
  curl -s -m 8 -o /dev/null -w "  HTTP: %{http_code} size=%{size_download} type=%{content_type}\n" "http://127.0.0.1:19999$IMG_PATH"
fi

echo
echo "########## 6. 容器状态 ##########"
docker compose ps --format 'table {{.Name}}\t{{.Status}}'
'''

sftp = c.open_sftp()
with sftp.file('/tmp/mnt.sh', 'w') as f:
    f.write(script)
sftp.close()
c.exec_command('docker cp /tmp/mnt.sh jenkins:/tmp/mnt.sh', timeout=60)[1].read()

drv = '''#!/bin/bash
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  /tmp/mnt.sh deploy@10.0.10.14:/tmp/mnt.sh
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  deploy@10.0.10.14 "bash /tmp/mnt.sh"
'''
sftp = c.open_sftp()
with sftp.file('/tmp/mntdrv.sh', 'w') as f:
    f.write(drv)
sftp.close()
c.exec_command('docker cp /tmp/mntdrv.sh jenkins:/tmp/mntdrv.sh', timeout=60)[1].read()

_, o, e = c.exec_command('docker exec jenkins bash /tmp/mntdrv.sh', timeout=600)
print(o.read().decode('utf-8', 'replace'))
er = e.read().decode('utf-8', 'replace')
if er.strip() and 'Authorized' not in er:
    print('STDERR:', er[:400])
c.close()
