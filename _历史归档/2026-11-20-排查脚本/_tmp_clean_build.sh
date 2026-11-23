#!/bin/bash
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
D=/opt/homebrew/bin/docker

echo "===== 1. 丢弃坏容器，重建干净的 ====="
$D rm -f php-build 2>/dev/null
$D run -d --name php-build \
  -e HTTP_PROXY=http://10.0.33.68:7897 \
  -e HTTPS_PROXY=http://10.0.33.68:7897 \
  -e http_proxy=http://10.0.33.68:7897 \
  -e https_proxy=http://10.0.33.68:7897 \
  --entrypoint /bin/bash \
  php:8.2-fpm -c 'sleep 7200'
sleep 2
echo "新容器: $($D ps --filter name=php-build --format '{{.Status}}')"

echo
echo "===== 2. 一次性装完全部依赖（阿里云源 + 长超时 + 多次重试）====="
echo "开始: $(date '+%H:%M:%S')"

$D exec php-build bash -c '
set -uo pipefail

# 换阿里云源
sed -i -e "s|deb.debian.org|mirrors.aliyun.com|g" \
       -e "s|security.debian.org|mirrors.aliyun.com|g" \
       /etc/apt/sources.list.d/debian.sources

# apt 增强：超时、重试
cat > /etc/apt/apt.conf.d/99net <<EOF
Acquire::Retries "10";
Acquire::http::Timeout "120";
Acquire::https::Timeout "120";
EOF

# update 多试
for i in 1 2 3; do
  apt-get update -qq >/dev/null 2>&1 && { echo "UPDATE_OK"; break; }
  echo "update 重试 $i"
  sleep 5
done

# 一次装全，失败自动继续
PKGS="ca-certificates curl git unzip libzip-dev libicu-dev libpng-dev libjpeg62-turbo-dev libfreetype6-dev libmagickwand-dev libxml2-dev libonig-dev libsodium-dev libpq-dev"
for i in 1 2 3 4 5; do
  echo "--- 依赖安装第 $i 轮 ---"
  apt-get install -y --no-install-recommends $PKGS > /tmp/inst.log 2>&1
  rc=$?
  if [ $rc -eq 0 ]; then echo "DEPS_OK"; break; fi
  echo "失败(rc=$rc)，缺失:"
  grep -oE "Failed to fetch [^ ]*" /tmp/inst.log | head -3
  apt-get --fix-broken install -y >/dev/null 2>&1 || true
  sleep 6
done

echo
echo "=== 头文件确认 ==="
for f in /usr/include/zip.h /usr/include/pq/libpq-fe.h /usr/include/oniguruma.h /usr/include/ImageMagick-7 /usr/include/freetype2; do
  [ -e "$f" ] && echo "OK   $f" || echo "MISS $f"
done
' 2>&1 | tail -30

echo "结束: $(date '+%H:%M:%S')"
