#!/bin/bash
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
D=/opt/homebrew/bin/docker

echo "===== 逐个补齐缺失的 dev 包 ====="
$D exec php-build bash -c '
set -uo pipefail

# 单独装，失败就重试，避免一个失败拖垮全部
for pkg in libpq-dev libonig-dev libmagickwand-dev libjpeg62-turbo-dev libfreetype6-dev libpng-dev libicu-dev; do
  echo "--- 安装 $pkg ---"
  for try in 1 2 3 4; do
    if apt-get install -y --fix-missing --no-install-recommends "$pkg" >/tmp/p.log 2>&1; then
      echo "  OK $pkg"
      break
    fi
    if [ $try -eq 4 ]; then
      echo "  FAIL $pkg"
      tail -2 /tmp/p.log
    fi
    sleep 4
  done
done

echo
echo "=== 头文件检查 ==="
for f in /usr/include/zip.h /usr/include/pq/libpq-fe.h /usr/include/oniguruma.h /usr/include/ImageMagick-7; do
  [ -e "$f" ] && echo "OK   $f" || echo "MISS $f"
done
' 2>&1 | tail -30
