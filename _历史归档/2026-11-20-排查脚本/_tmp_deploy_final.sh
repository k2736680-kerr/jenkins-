#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/1005
export DOCKER_HOST=unix:///run/user/1005/docker.sock
set -e

echo "=== 1. 目录现状 ==="
ls -ld /data/volumes/vega-server /data/volumes/vega-server/* 2>&1 | head -8
ls -ld /data/logs/vega-server /data/logs/vega-server/* 2>&1 | head -5
echo "--- 写权限 ---"
for d in /data/volumes/vega-server /data/logs/vega-server /data/stacks/vega-server; do
  [ -w "$d" ] && echo "$d WRITABLE" || echo "$d NOT_WRITABLE"
done

echo "=== 2. 建子目录 ==="
mkdir -p /data/volumes/vega-server/framework/cache \
         /data/volumes/vega-server/framework/sessions \
         /data/volumes/vega-server/framework/views \
         /data/volumes/vega-server/bootstrap-cache \
         /data/logs/vega-server/app /data/logs/vega-server/nginx
echo "dirs ok"
ls -ld /data/volumes/vega-server/framework /data/volumes/vega-server/bootstrap-cache

echo "=== 3. 镜像在不在 ==="
docker images moyoung-ap-southeast-1.cr.volces.com/service/vega-server --format '{{.Tag}} {{.Size}}'

echo "=== 4. compose 文件 ==="
ls -l /data/stacks/vega-server/docker-compose.yaml 2>&1
grep -c 'HTTP_PROXY' /data/stacks/vega-server/docker-compose.yaml 2>/dev/null || echo NO_COMPOSE

echo "=== 5. 启动 ==="
cd /data/stacks/vega-server
docker compose up -d --force-recreate 2>&1 | tail -6

echo "=== 6. 等待 ==="
for i in $(seq 1 30); do
  code=$(curl -s -m 6 -o /dev/null -w '%{http_code}' http://127.0.0.1:19999/admin/auth/login)
  echo "poll=$i http=$code"
  case "$code" in 200) break ;; esac
  sleep 3
done

echo "=== 7. 容器 / 代理 / gRPC ==="
docker ps --filter name=vega-server --format '{{.Names}} {{.Status}}' 2>&1
docker exec vega-server bash -lc 'env | grep -iE "^https?_proxy" || echo NO_PROXY_ENV' 2>&1
docker exec vega-server bash -lc 'getent hosts host.docker.internal; timeout 4 bash -c "echo > /dev/tcp/host.docker.internal/9509" 2>/dev/null && echo GRPC_REACHABLE || echo GRPC_UNREACHABLE' 2>&1

echo "=== 8. 容器日志 ==="
docker logs --tail 10 vega-server 2>&1 | tail -10
