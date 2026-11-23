#!/bin/bash
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
D=/opt/homebrew/bin/docker

echo "===== 用 --fix-missing 续传（已下载的包会跳过）====="
for i in 1 2 3 4 5 6; do
  echo "--- 第 $i 轮 ---"
  RESULT=$($D exec php-build bash -c '
    apt-get install -y --fix-missing --no-install-recommends \
      ca-certificates curl git unzip \
      libzip-dev libicu-dev libpng-dev libjpeg62-turbo-dev \
      libfreetype6-dev libmagickwand-dev libxml2-dev libonig-dev \
      libsodium-dev libpq-dev 2>&1 | tail -3
    echo "EXIT_MARKER"
  ' 2>&1)
  echo "$RESULT" | tail -4
  
  # 检查关键头文件是否齐了
  CHECK=$($D exec php-build bash -c '[ -e /usr/include/zip.h ] && echo ZIPE_OK || echo ZIPE_NO' 2>&1 | tr -d '\r')
  echo "  zip.h: $CHECK"
  if echo "$CHECK" | grep -q ZIPE_OK; then
    echo ">>> 依赖已装齐"
    break
  fi
  sleep 8
done

echo
echo "===== 最终验证 ====="
$D exec php-build bash -c '
for f in /usr/include/zip.h /usr/include/pq/libpq-fe.h /usr/include/libxml2 /usr/include/oniguruma.h; do
  [ -e "$f" ] && echo "OK   $f" || echo "MISS $f"
done
dpkg -l | grep -cE "^ii.*(libzip-dev|libpq-dev|libmagickwand-dev)" || true
' 2>&1 | tail -8
