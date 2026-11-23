#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/1005
export DOCKER_HOST=unix:///run/user/1005/docker.sock
set -e
IMG=moyoung-ap-southeast-1.cr.volces.com/service/vega-server:b3c3ab6-arm64-fpm

echo "=== 1. 加载镜像 ==="
docker load -i /tmp/vega-fpm.tar.gz 2>&1 | tail -2
docker inspect -f 'arch={{.Architecture}} user={{.Config.User}} entry={{json .Config.Entrypoint}}' "$IMG"

echo "=== 2. 准备目录 ==="
mkdir -p /data/stacks/vega-server
mkdir -p /data/volumes/vega-server/framework/cache \
         /data/volumes/vega-server/framework/sessions \
         /data/volumes/vega-server/framework/views \
         /data/volumes/vega-server/bootstrap-cache
mkdir -p /data/logs/vega-server/app /data/logs/vega-server/nginx
echo "dirs:"
ls -ldn /data/volumes/vega-server/framework /data/logs/vega-server/app

echo "=== 3. nginx 配置 ==="
cat > /data/stacks/vega-server/nginx.conf <<'NGX'
server {
    listen 80;
    server_name _;
    root /var/www/html/public;
    index index.php index.html;

    access_log /var/log/nginx/access.log;
    error_log  /var/log/nginx/error.log warn;

    client_max_body_size 100m;

    location / {
        try_files $uri $uri/ /index.php?$query_string;
    }

    location ~ \.php$ {
        include fastcgi_params;
        fastcgi_pass php:9000;
        fastcgi_param SCRIPT_FILENAME /var/www/html/public$fastcgi_script_name;
        fastcgi_param SCRIPT_NAME     $fastcgi_script_name;
        fastcgi_read_timeout 300s;
    }

    location ~ /\.ht { deny all; }
}
NGX
echo ok

echo "=== 4. compose ==="
cat > /data/stacks/vega-server/docker-compose.yaml <<'YAML'
services:
  php:
    image: moyoung-ap-southeast-1.cr.volces.com/service/vega-server:b3c3ab6-arm64-fpm
    container_name: vega-php
    volumes:
      - /data/stacks/vega-server/.env:/run/config/app.env:ro
      - /data/volumes/vega-server/framework:/var/www/html/storage/framework
      - /data/logs/vega-server/app:/var/www/html/storage/logs
      - /data/volumes/vega-server/bootstrap-cache:/var/www/html/bootstrap/cache
    environment:
      HTTP_PROXY: ""
      HTTPS_PROXY: ""
      http_proxy: ""
      https_proxy: ""
      NO_PROXY: "localhost,127.0.0.1,10.0.0.0/8,172.16.0.0/12,192.168.0.0/16,.moyoung.com,.volces.com,host.docker.internal,php"
      no_proxy: "localhost,127.0.0.1,10.0.0.0/8,172.16.0.0/12,192.168.0.0/16,.moyoung.com,.volces.com,host.docker.internal,php"
    extra_hosts:
      - "host.docker.internal:10.0.10.14"
    restart: unless-stopped

  nginx:
    image: docker.m.daocloud.io/library/nginx:1.27-alpine
    container_name: vega-nginx
    ports:
      - "19999:80"
    volumes:
      - /data/stacks/vega-server/nginx.conf:/etc/nginx/conf.d/default.conf:ro
      - /data/logs/vega-server/nginx:/var/log/nginx
    depends_on:
      - php
    restart: unless-stopped
YAML
echo ok

echo "=== 5. 启动 ==="
cd /data/stacks/vega-server
docker compose up -d 2>&1 | tail -8
sleep 12

echo "=== 6. 状态 ==="
docker ps -a --format '{{.Names}} | {{.Status}}' | grep -i vega || echo NO_VEGA
echo "--- 页面 ---"
for i in $(seq 1 20); do
  code=$(curl -s -m 6 -o /dev/null -w '%{http_code}' http://127.0.0.1:19999/admin/auth/login)
  echo "poll=$i http=$code"
  case "$code" in 200) break ;; esac
  sleep 3
done
echo "--- php 日志 ---"
docker logs --tail 8 vega-php 2>&1 | tail -8
echo "--- nginx 日志 ---"
docker logs --tail 8 vega-nginx 2>&1 | tail -8
