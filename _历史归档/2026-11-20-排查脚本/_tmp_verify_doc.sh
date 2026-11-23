#!/bin/bash
echo "=== 1. 基础镜像是否存在 ==="
for reg in "php-runtime" "service/php-runtime"; do
  echo "--- 查 $reg ---"
  docker images | grep -i "php-runtime" | head -5 || echo "无 php-runtime 镜像"
done

echo
echo "=== 2. 是否推送过仓库 ==="
docker images moyoung-ap-southeast-1.cr.volces.com/service/php-runtime --format '{{.Tag}} {{.Size}}' 2>/dev/null || echo "仓库无常驻镜像"

echo
echo "=== 3. vega 相关镜像 ==="
docker images moyoung-ap-southeast-1.cr.volces.com/service/vega-server --format '{{.Tag}} {{.Size}} {{.CreatedSince}}' | head -8

echo
echo "=== 4. 155 上的构建目录 ==="
ls -d /home/kerr/vega-build 2>/dev/null && ls /home/kerr/vega-build/docker/ 2>/dev/null
ls -d /home/kerr/php-runtime 2>/dev/null || echo "155 无 php-runtime 目录"
