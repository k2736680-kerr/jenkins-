#!/bin/bash
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
D=/opt/homebrew/bin/docker

echo "===== 安装编译依赖 + 扩展（原生 arm64，无需 qemu）====="
echo "开始: $(date '+%H:%M:%S')"

$D exec php-build bash -c '
set -euo pipefail

echo "=== 1. 装编译依赖 ==="
apt-get install -y --no-install-recommends \
  ca-certificates curl git unzip \
  libzip-dev libicu-dev libpng-dev libjpeg62-turbo-dev \
  libfreetype6-dev libmagickwand-dev libxml2-dev libonig-dev \
  libsodium-dev libpq-dev 2>&1 | tail -3

echo "=== 2. 核心扩展 ==="
docker-php-ext-configure gd --with-freetype --with-jpeg
docker-php-ext-install -j"$(nproc)" bcmath gd intl opcache pdo_mysql pdo_pgsql soap zip 2>&1 | tail -3

echo "=== 3. PECL 扩展 ==="
pecl install redis grpc imagick 2>&1 | tail -5
docker-php-ext-enable redis grpc imagick

echo "=== 4. Composer ==="
curl -fsSL https://getcomposer.org/installer | php -- --install-dir=/usr/local/bin --filename=composer
composer --version

echo "=== 5. 验证 ==="
for ext in grpc redis imagick zip intl gd bcmath soap pdo_mysql pdo_pgsql opcache; do
  php -m | grep -qi "^${ext}$" && echo "OK $ext" || echo "MISSING $ext"
done
php -v | head -1
' 2>&1 | tail -40

echo
echo "结束: $(date '+%H:%M:%S')"
