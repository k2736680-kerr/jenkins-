#!/bin/bash
set -euo pipefail
BASE=moyoung-ap-southeast-1.cr.volces.com/service/vega-server:b3c3ab6-arm64-grpc
NEW=moyoung-ap-southeast-1.cr.volces.com/service/vega-server:b3c3ab6-arm64-fpm

echo "=== 1. 基于现有 arm64-grpc 镜像派生 ==="
CID=$(docker create --entrypoint /bin/true "$BASE")
echo "cid=$CID"

echo "=== 2. 写入 fpm 配置与入口 ==="
docker cp /tmp/zz-rootless.conf "$CID:/etc/php/8.2/fpm/pool.d/zz-rootless.conf"
docker cp /tmp/start-fpm-only "$CID:/usr/local/bin/start-fpm-only"
docker commit \
  --change 'ENTRYPOINT ["start-fpm-only"]' \
  --change 'CMD []' \
  --change 'WORKDIR /var/www/html' \
  --change 'EXPOSE 9000' \
  --change 'USER 0:0' \
  "$CID" "$NEW" >/dev/null
docker rm -f "$CID" >/dev/null

echo "=== 3. 校验 ==="
docker inspect -f 'arch={{.Architecture}} user={{.Config.User}} entry={{json .Config.Entrypoint}}' "$NEW"

echo "=== 4. 测试 fpm 能否启动 ==="
docker run --rm --platform linux/arm64 --entrypoint /bin/bash "$NEW" -c '
  chmod +x /usr/local/bin/start-fpm-only
  ls -l /etc/php/8.2/fpm/pool.d/zz-rootless.conf
  /usr/sbin/php-fpm8.2 -t 2>&1 | tail -3
' 2>&1 | tail -8

docker images "$NEW" --format '{{.Repository}}:{{.Tag}} {{.Size}}'
