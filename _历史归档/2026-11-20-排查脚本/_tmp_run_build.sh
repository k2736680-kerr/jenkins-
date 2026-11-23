#!/bin/bash
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
D=/opt/homebrew/bin/docker

echo "===== 1. 用 docker run 起容器（网络已验证可用）====="
$D rm -f php-build 2>/dev/null
$D run -d --name php-build \
  -e HTTP_PROXY=http://10.0.33.68:7897 \
  -e HTTPS_PROXY=http://10.0.33.68:7897 \
  -e http_proxy=http://10.0.33.68:7897 \
  -e https_proxy=http://10.0.33.68:7897 \
  --entrypoint /bin/bash \
  php:8.2-fpm -c 'sleep 7200'
echo "容器已启动: $($D ps --filter name=php-build --format '{{.Status}}')"

echo
echo "===== 2. 容器内网络测试 ====="
$D exec php-build bash -c '
  echo "--- apt 源替换为阿里云 ---"
  sed -i -e "s|deb.debian.org|mirrors.aliyun.com|g" \
         -e "s|security.debian.org|mirrors.aliyun.com|g" \
         /etc/apt/sources.list.d/debian.sources 2>/dev/null
  echo "--- apt update 测试 ---"
  timeout 120 apt-get update -qq 2>&1 | tail -3 && echo "APT_UPDATE_OK" || echo "APT_UPDATE_FAIL"
'
