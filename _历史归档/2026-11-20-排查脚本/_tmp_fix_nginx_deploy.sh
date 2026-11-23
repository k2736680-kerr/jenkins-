#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/1005
export DOCKER_HOST=unix:///run/user/1005/docker.sock
set -e

echo "=== 1. 停掉重启中的容器 ==="
docker rm -f vega-server 2>/dev/null || true

echo "=== 2. 起一个临时容器改 nginx 配置并提交 ==="
CID=$(docker create moyoung-ap-southeast-1.cr.volces.com/service/vega-server:b3c3ab6-arm64)
docker cp /tmp/nginx-new.conf "$CID:/etc/nginx/nginx.conf"
docker cp /tmp/default-new.conf "$CID:/etc/nginx/sites-available/vega.conf"
docker commit \
  --change 'ENTRYPOINT ["start-container"]' \
  --change 'WORKDIR /var/www/html' \
  --change 'EXPOSE 80' \
  "$CID" moyoung-ap-southeast-1.cr.volces.com/service/vega-server:b3c3ab6-arm64-rootless >/dev/null
docker rm -f "$CID" >/dev/null
echo "image rebuilt"

echo "=== 3. 校验镜像内日志路径 ==="
docker run --rm --entrypoint grep moyoung-ap-southeast-1.cr.volces.com/service/vega-server:b3c3ab6-arm64-rootless -n 'error_log' /etc/nginx/nginx.conf

echo "=== 4. compose 改为挂 /data/logs/nginx ==="
cat > /data/stacks/vega-server/docker-compose.yaml <<'YAML'
services:
  app:
    image: moyoung-ap-southeast-1.cr.volces.com/service/vega-server:b3c3ab6-arm64-rootless
    container_name: vega-server
    ports:
      - "19999:80"
    volumes:
      - /data/stacks/vega-server/.env:/run/config/app.env:ro
      - /data/volumes/vega-server/framework:/var/www/html/storage/framework
      - /data/logs/vega-server/app:/var/www/html/storage/logs
      - /data/volumes/vega-server/bootstrap-cache:/var/www/html/bootstrap/cache
      - /data/logs/vega-server/nginx:/data/logs/nginx
    environment:
      HTTP_PROXY: ""
      HTTPS_PROXY: ""
      http_proxy: ""
      https_proxy: ""
      NO_PROXY: "localhost,127.0.0.1,10.0.0.0/8,172.16.0.0/12,192.168.0.0/16,.moyoung.com,.volces.com,host.docker.internal"
      no_proxy: "localhost,127.0.0.1,10.0.0.0/8,172.16.0.0/12,192.168.0.0/16,.moyoung.com,.volces.com,host.docker.internal"
    extra_hosts:
      - "host.docker.internal:host-gateway"
    restart: unless-stopped
    logging:
      driver: json-file
      options:
        max-size: "50m"
        max-file: "5"
YAML

mkdir -p /data/logs/vega-server/nginx

echo "=== 5. 启动 ==="
cd /data/stacks/vega-server
docker compose up -d --force-recreate 2>&1 | tail -5

echo "=== 6. 等待 ==="
for i in $(seq 1 25); do
  code=$(curl -s -m 6 -o /dev/null -w '%{http_code}' http://127.0.0.1:19999/admin/auth/login)
  echo "poll=$i http=$code"
  case "$code" in 200) break ;; esac
  sleep 3
done

echo "=== 7. 状态 ==="
docker ps -a --format '{{.Names}} | {{.Status}}' | grep -i vega
echo "--- nginx 日志是否落地 ---"
ls -l /data/logs/vega-server/nginx/ 2>&1 | head -5
echo "--- 容器日志 ---"
docker logs --tail 8 vega-server 2>&1 | tail -8
