#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/1005
export DOCKER_HOST=unix:///run/user/1005/docker.sock

echo "=== 1. 现有镜像 ==="
docker images moyoung-ap-southeast-1.cr.volces.com/service/vega-server --format '{{.Tag}} {{.Size}}' 2>&1 | head -6

echo
echo "=== 2. 检查 grpc 镜像能否作为 fpm 运行 ==="
IMG=moyoung-ap-southeast-1.cr.volces.com/service/vega-server:b3c3ab6-arm64-grpc
docker run --rm --entrypoint /bin/bash "$IMG" -c 'ls -l /usr/sbin/php-fpm8.2; ls -l /usr/local/bin/start-fpm-only 2>/dev/null || echo "无 start-fpm-only"' 2>&1 | tail -4

echo
echo "=== 3. 当前容器状态 ==="
docker ps -a --format '{{.Names}} | {{.Status}}' 2>&1 | grep -i vega || echo "无 vega 容器"

echo
echo "=== 4. .env 是否存在 ==="
ls -l /data/stacks/vega-server/.env 2>&1
ls -l /data/stacks/vega-server/ 2>&1

echo
echo "=== 5. 目录状态 ==="
ls -ldn /data/volumes/vega-server /data/logs/vega-server 2>&1
ls -ldn /data/volumes/vega-server/* /data/logs/vega-server/* 2>/dev/null | head -6
