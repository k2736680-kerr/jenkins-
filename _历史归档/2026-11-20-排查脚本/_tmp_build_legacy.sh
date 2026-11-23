#!/bin/bash
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
D=/opt/homebrew/bin/docker
cd /Users/admin/php-runtime || exit 1

# 首选：用阿里云 debian 源，避免 apt 全靠代理
cat > Dockerfile.build <<'DOCKERFILE'
FROM php:8.2-fpm

RUN set -euo pipefail \
 && if [ -f /etc/apt/sources.list.d/debian.sources ]; then \
      sed -i -e 's|deb.debian.org|mirrors.aliyun.com|g' \
             -e 's|security.debian.org|mirrors.aliyun.com|g' \
             /etc/apt/sources.list.d/debian.sources; \
    fi \
 && apt-get update \
 && apt-get install -y --no-install-recommends \
      ca-certificates curl git unzip \
      libzip-dev libicu-dev libpng-dev libjpeg62-turbo-dev \
      libfreetype6-dev libmagickwand-dev libxml2-dev libonig-dev \
      libsodium-dev libpq-dev \
 && rm -rf /var/lib/apt/lists/*

RUN set -euo pipefail \
 && docker-php-ext-configure gd --with-freetype --with-jpeg \
 && docker-php-ext-install -j"$(nproc)" \
      bcmath gd intl opcache pdo_mysql pdo_pgsql soap zip

RUN set -euo pipefail \
 && pecl install redis grpc imagick \
 && docker-php-ext-enable redis grpc imagick \
 && rm -rf /tmp/pear /tmp/*.tgz

RUN set -euo pipefail \
 && curl -fsSL https://getcomposer.org/installer \
      | php -- --install-dir=/usr/local/bin --filename=composer

RUN set -euo pipefail \
 && for ext in grpc redis imagick zip intl gd bcmath soap pdo_mysql pdo_pgsql opcache; do \
      php -m | grep -qi "^${ext}$" || { echo "ERROR: missing ${ext}"; exit 1; }; \
    done \
 && php -v

WORKDIR /var/www/html
EXPOSE 9000
CMD ["php-fpm", "-F"]
DOCKERFILE

echo "===== 用传统 builder（DOCKER_BUILDKIT=0）构建 ====="
echo "开始: $(date '+%H:%M:%S')"

DOCKER_BUILDKIT=0 $D build \
  --build-arg HTTP_PROXY=http://10.0.33.68:7897 \
  --build-arg HTTPS_PROXY=http://10.0.33.68:7897 \
  --build-arg http_proxy=http://10.0.33.68:7897 \
  --build-arg https_proxy=http://10.0.33.68:7897 \
  --network host \
  -t php-runtime:8.2-fpm \
  -f Dockerfile.build . 2>&1 | tail -30

echo "结束: $(date '+%H:%M:%S')"
$D images php-runtime --format '{{.Repository}}:{{.Tag}} {{.Size}}'
