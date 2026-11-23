#!/bin/bash
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
D=/opt/homebrew/bin/docker
cd /Users/admin/php-runtime || exit 1

echo "===== 构建基础镜像（原生 arm64）====="
echo "开始时间: $(date '+%H:%M:%S')"

$D build \
  --build-arg HTTP_PROXY=http://10.0.33.68:7897 \
  --build-arg HTTPS_PROXY=http://10.0.33.68:7897 \
  -t php-runtime:8.2-fpm \
  . 2>&1 | tail -40

echo
echo "结束时间: $(date '+%H:%M:%S')"
echo "===== 结果 ====="
$D images php-runtime --format '{{.Repository}}:{{.Tag}} {{.Size}}'
