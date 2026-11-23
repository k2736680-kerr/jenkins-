#!/bin/bash
set -euo pipefail
cd /home/kerr/vega-build
export HTTP_PROXY=http://10.0.30.155:17887
export HTTPS_PROXY=http://10.0.30.155:17887
export NO_PROXY=localhost,127.0.0.1,10.0.0.0/8,.moyoung.com,.volces.com
IMG=moyoung-ap-southeast-1.cr.volces.com/service/vega-server:b3c3ab6-arm64-fpm

echo "=== .dockerignore 是否挡住 vendor ==="
grep -nE 'vendor|^\\*' .dockerignore 2>/dev/null || echo "无 vendor 排除"

echo "=== 构建（官方 php:8.2-fpm 基础，原生 arm64 由 qemu 执行）==="
time timeout 2400 docker build \
  --platform linux/arm64 \
  --network=host \
  --build-arg HTTP_PROXY="$HTTP_PROXY" \
  --build-arg HTTPS_PROXY="$HTTPS_PROXY" \
  --build-arg NO_PROXY="$NO_PROXY" \
  --build-arg PREBUILT_VENDOR=1 \
  -f docker/8.2-fpm/Dockerfile \
  -t "$IMG" . 2>&1 | tail -25

echo "=== 结果 ==="
docker inspect -f 'arch={{.Architecture}} user={{.Config.User}} entry={{json .Config.Entrypoint}}' "$IMG" 2>&1
docker run --rm --entrypoint php "$IMG" -m 2>/dev/null | grep -E '^(grpc|redis|imagick|zip|intl|gd)$' | tr '\n' ' '
echo
docker run --rm --entrypoint php "$IMG" -v 2>/dev/null | head -1
