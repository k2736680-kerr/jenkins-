#!/bin/bash
IMG=php:8.2-fpm

echo "=== 1. Debian 源里有没有预编译的 PHP 扩展包 ==="
docker run --rm --platform linux/arm64 --entrypoint bash "$IMG" -c '
apt-get update -qq 2>/dev/null
echo "--- 搜索 php8.2 相关包 ---"
apt-cache search "php8.2" 2>/dev/null | head -20
echo "--- 是否有 php8.2-* 扩展包 ---"
apt-cache search "^php" 2>/dev/null | head -20
' 2>&1 | tail -30

echo
echo "=== 2. pecl 能装哪些（需要编译）==="
echo "grpc, redis, imagick -> 走 pecl 编译"
echo "zip, intl, gd, bcmath, soap, pdo_mysql, pdo_pgsql -> 走 docker-php-ext-install"

echo
echo "=== 3. 编译依赖 ===
"
docker run --rm --platform linux/arm64 --entrypoint bash "$IMG" -c '
echo "编译器: $(command -v gcc || echo 无)"
echo "make: $(command -v make || echo 无)"
echo "phpize: $(command -v phpize || echo 无)"
' 2>&1
