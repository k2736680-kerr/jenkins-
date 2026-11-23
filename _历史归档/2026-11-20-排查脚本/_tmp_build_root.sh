#!/bin/bash
set -euo pipefail
cd /home/kerr/vega-build
export HTTP_PROXY=http://10.0.30.155:17887
export HTTPS_PROXY=http://10.0.30.155:17887
export NO_PROXY=localhost,127.0.0.1,10.0.0.0/8,.moyoung.com,.volces.com
IMG=moyoung-ap-southeast-1.cr.volces.com/service/vega-server:b3c3ab6-arm64-root

echo "=== vendor 状态 ==="
[ -f vendor/autoload.php ] && du -sh vendor || echo NO_VENDOR

echo "=== 构建 arm64 ==="
time timeout 2400 docker build \
  --platform linux/arm64 \
  --network=host \
  --build-arg HTTP_PROXY="$HTTP_PROXY" \
  --build-arg HTTPS_PROXY="$HTTPS_PROXY" \
  --build-arg NO_PROXY="$NO_PROXY" \
  --build-arg PREBUILT_VENDOR=1 \
  -f docker/8.2-prod/Dockerfile \
  -t "$IMG" . 2>&1 | tail -15

echo "=== 校验 ==="
docker inspect -f 'arch={{.Architecture}} user={{.Config.User}}' "$IMG"
docker run --rm --entrypoint php "$IMG" -m 2>/dev/null | grep -c grpc || true
docker run --rm --entrypoint grep "$IMG" -n 'user' /etc/nginx/nginx.conf | head -2
