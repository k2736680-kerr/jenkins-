#!/bin/bash
IMG=php:8.2-fpm
echo "=== 架构与版本 ==="
docker inspect -f 'arch={{.Architecture}}' "$IMG"
docker run --rm --platform linux/arm64 --entrypoint php "$IMG" -v 2>/dev/null | head -1
echo
echo "=== 已装扩展 ==="
docker run --rm --platform linux/arm64 --entrypoint php "$IMG" -m 2>/dev/null | tr '\n' ' '
echo
echo "=== 缺少哪些关键扩展 ==="
for ext in grpc redis imagick zip intl gd bcmath soap pdo_mysql pdo_pgsql; do
  if docker run --rm --platform linux/arm64 --entrypoint php "$IMG" -m 2>/dev/null | grep -qi "^${ext}$"; then
    echo "有 $ext"
  else
    echo "缺 $ext"
  fi
done
echo
echo "=== 是否有 docker-php-ext-install / pecl ==="
docker run --rm --platform linux/arm64 --entrypoint bash "$IMG" -c 'command -v docker-php-ext-install; command -v pecl; command -v docker-php-ext-enable' 2>&1
echo
echo "=== 基础系统 ==="
docker run --rm --platform linux/arm64 --entrypoint cat "$IMG" /etc/os-release 2>/dev/null | head -3
