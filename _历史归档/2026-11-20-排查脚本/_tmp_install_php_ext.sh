#!/bin/bash
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
D=/opt/homebrew/bin/docker

echo "===== 1. 确认 libpq-dev 状态 ====="
$D exec php-build bash -c '
dpkg -l libpq-dev 2>/dev/null | tail -1
echo "--- 找 libpq-fe.h ---"
find /usr/include -name "libpq-fe.h" 2>/dev/null | head -3
echo "--- pg_config ---"
which pg_config 2>/dev/null || echo "无 pg_config"
'

echo
echo "===== 2. 装 PHP 扩展 ====="
echo "开始: $(date '+%H:%M:%S')"

$D exec php-build bash -c '
set -uo pipefail

echo "=== 2a. 核心扩展 ==="
docker-php-ext-configure gd --with-freetype --with-jpeg 2>&1 | tail -2
for ext in bcmath gd intl opcache pdo_mysql soap zip; do
  echo "--- $ext ---"
  docker-php-ext-install -j"$(nproc)" "$ext" > /tmp/ext_$ext.log 2>&1 && echo "  OK $ext" || { echo "  FAIL $ext"; tail -3 /tmp/ext_$ext.log; }
done

echo "=== 2b. pdo_pgsql（头文件路径可能不同）==="
docker-php-ext-install -j"$(nproc)" pdo_pgsql > /tmp/ext_pgsql.log 2>&1 && echo "  OK pdo_pgsql" || { echo "  FAIL pdo_pgsql"; tail -5 /tmp/ext_pgsql.log; }

echo "=== 2c. PECL 扩展 ==="
for ext in redis grpc imagick; do
  echo "--- pecl $ext ---"
  printf "\n" | pecl install "$ext" > /tmp/pecl_$ext.log 2>&1 && echo "  OK $ext" || { echo "  FAIL $ext"; tail -5 /tmp/pecl_$ext.log; }
done
docker-php-ext-enable redis grpc imagick 2>&1 | tail -2

echo
echo "=== 2d. 最终扩展列表 ==="
php -m | grep -E "^(grpc|redis|imagick|zip|intl|gd|bcmath|soap|pdo_mysql|pdo_pgsql|opcache)$" | tr "\n" " "
echo
php -v | head -1
' 2>&1 | tail -40

echo "结束: $(date '+%H:%M:%S')"
