#!/bin/bash
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
D=/opt/homebrew/bin/docker

echo "===== 重试装依赖（502 是代理瞬时错误）====="
$D exec php-build bash -c '
set -uo pipefail
for attempt in 1 2 3; do
  echo "--- 第 $attempt 次尝试 ---"
  if apt-get install -y --no-install-recommends \
      ca-certificates curl git unzip \
      libzip-dev libicu-dev libpng-dev libjpeg62-turbo-dev \
      libfreetype6-dev libmagickwand-dev libxml2-dev libonig-dev \
      libsodium-dev libpq-dev > /tmp/apt.log 2>&1; then
    echo "APT_INSTALL_OK"
    break
  fi
  echo "失败，tail:"
  tail -5 /tmp/apt.log
  apt-get update -qq 2>&1 | tail -2
  sleep 5
done

echo "=== 验证关键头文件 ==="
for f in /usr/include/zip.h /usr/include/pq/libpq-fe.h /usr/include/ImageMagick-7; do
  [ -e "$f" ] && echo "OK $f" || echo "MISSING $f"
done
' 2>&1 | tail -25
