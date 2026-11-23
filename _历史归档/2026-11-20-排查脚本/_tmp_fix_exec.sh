#!/bin/bash
set -euo pipefail
OLD=moyoung-ap-southeast-1.cr.volces.com/service/vega-server:b3c3ab6-arm64-fpm
NEW=moyoung-ap-southeast-1.cr.volces.com/service/vega-server:b3c3ab6-arm64-fpm2

echo "=== 1. 起容器补可执行位 ==="
CID=$(docker create --entrypoint /bin/true "$OLD")
docker cp /tmp/start-fpm-only "$CID:/usr/local/bin/start-fpm-only"
docker start -a "$CID" >/dev/null 2>&1 || true

# 用一次性容器执行 chmod 后再提交
FIX=$(docker create --entrypoint /bin/sh "$OLD" -c 'chmod 755 /usr/local/bin/start-fpm-only && ls -l /usr/local/bin/start-fpm-only')
docker cp /tmp/start-fpm-only "$FIX:/usr/local/bin/start-fpm-only"
docker start -a "$FIX" 2>&1 | tail -2
docker commit \
  --change 'ENTRYPOINT ["start-fpm-only"]' \
  --change 'CMD []' \
  --change 'WORKDIR /var/www/html' \
  --change 'EXPOSE 9000' \
  --change 'USER 0:0' \
  "$FIX" "$NEW" >/dev/null
docker rm -f "$FIX" "$CID" >/dev/null 2>&1 || true

echo "=== 2. 校验可执行位 ==="
docker run --rm --platform linux/arm64 --entrypoint /bin/sh "$NEW" -c 'ls -l /usr/local/bin/start-fpm-only' 2>&1 | tail -2

echo "=== 3. 试启动 ==="
docker run --rm --platform linux/arm64 --entrypoint /bin/sh "$NEW" -c '/usr/local/bin/start-fpm-only --version 2>&1 | head -2 || /usr/sbin/php-fpm8.2 -t' 2>&1 | tail -4

docker images "$NEW" --format '{{.Repository}}:{{.Tag}} {{.Size}}'
