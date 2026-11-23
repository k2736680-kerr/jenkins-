#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/1005
export DOCKER_HOST=unix:///run/user/1005/docker.sock
set -e

IMG=moyoung-ap-southeast-1.cr.volces.com/service/vega-server:b3c3ab6-arm64

echo "=== 1. 加载镜像（含 grpc 版本）==="
docker load -i /tmp/vega-grpc.tar.gz 2>&1 | tail -3
docker images "$IMG" --format '{{.Tag}} {{.Size}}'

echo "=== 2. 校验 grpc ==="
docker run --rm --entrypoint php "$IMG" -m 2>/dev/null | grep -i grpc || echo NO_GRPC

echo "=== 3. 写 compose（清空代理 + rootless 网关）==="
mkdir -p /data/volumes/vega-server/framework/cache /data/volumes/vega-server/framework/sessions
mkdir -p /data/volumes/vega-server/framework/views /data/volumes/vega-server/bootstrap-cache
mkdir -p /data/logs/vega-server/app /data/logs/vega-server/nginx

cat > /data/stacks/vega-server/docker-compose.yaml <<'YAML'
services:
  app:
    image: moyoung-ap-southeast-1.cr.volces.com/service/vega-server:b3c3ab6-arm64
    container_name: vega-server
    ports:
      - "19999:80"
    volumes:
      - /data/stacks/vega-server/.env:/run/config/app.env:ro
      - /data/volumes/vega-server/framework:/var/www/html/storage/framework
      - /data/logs/vega-server/app:/var/www/html/storage/logs
      - /data/volumes/vega-server/bootstrap-cache:/var/www/html/bootstrap/cache
      - /data/logs/vega-server/nginx:/var/log/nginx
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

echo "=== 4. 启动 ==="
cd /data/stacks/vega-server
docker compose up -d --force-recreate 2>&1 | tail -5

echo "=== 5. 等待 ==="
for i in $(seq 1 25); do
  code=$(curl -s -m 6 -o /dev/null -w '%{http_code}' http://127.0.0.1:19999/admin/auth/login)
  echo "poll=$i http=$code"
  case "$code" in 200) break ;; esac
  sleep 3
done

echo "=== 6. 容器与代理变量 ==="
docker ps --filter name=vega-server --format '{{.Names}} {{.Status}}'
docker exec vega-server bash -lc 'env | grep -iE "^https?_proxy" || echo NO_PROXY_ENV'

echo "=== 7. 宿主机 9509 在容器内可达性 ==="
docker exec vega-server bash -lc 'getent hosts host.docker.internal; timeout 4 bash -c "echo > /dev/tcp/host.docker.internal/9509" 2>/dev/null && echo GRPC_REACHABLE || echo GRPC_UNREACHABLE'
