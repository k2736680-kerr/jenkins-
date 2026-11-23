#!/bin/bash
IMG=moyoung-ap-southeast-1.cr.volces.com/service/vega-server:b3c3ab6-arm64-grpc
echo "=== 镜像信息 ==="
docker inspect -f 'arch={{.Architecture}} entry={{json .Config.Entrypoint}}' "$IMG" 2>&1

echo "=== 是否有 php-fpm ==="
docker run --rm --entrypoint /bin/bash "$IMG" -c 'command -v php-fpm8.2 || command -v php-fpm || echo NO_FPM' 2>&1 | tail -3

echo "=== 扩展 ==="
docker run --rm --entrypoint php "$IMG" -m 2>&1 | grep -E '^(grpc|redis|imagick|zip|intl|gd)$' | tr '\n' ' '
echo
echo "=== PHP 版本 ==="
docker run --rm --entrypoint php "$IMG" -v 2>&1 | head -1
