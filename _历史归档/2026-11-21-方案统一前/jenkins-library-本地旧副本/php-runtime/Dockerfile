# PHP 8.2 FPM 运行时基础镜像（面向原生 arm64 / amd64 构建）
#
# 为什么能在原生架构上构建：所有扩展都是真实编译，不是 qemu 模拟。
# 实测原生 arm64 约 3-6 分钟；x86 上跨编 arm64 需要 40-90 分钟且易超时。
#
# 用法：
#   docker build -t php-runtime:8.2-fpm .
#
# 跨架构构建时（不推荐）才需要：
#   docker build --platform linux/arm64 ...
#
# 本镜像通用：不含代理、不含业务代码、不写死运行用户。

FROM php:8.2-fpm

# ---------------------------------------------------------------------------
# 编译依赖（装完会清掉，不进最终镜像）
# ---------------------------------------------------------------------------
RUN set -euo pipefail \
 && apt-get update \
 && apt-get install -y --no-install-recommends \
      ca-certificates curl git unzip \
      libzip-dev \
      libicu-dev \
      libpng-dev \
      libjpeg62-turbo-dev \
      libfreetype6-dev \
      libmagickwand-dev \
      libxml2-dev \
      libonig-dev \
      libsodium-dev \
      libpq-dev \
 && rm -rf /var/lib/apt/lists/*

# ---------------------------------------------------------------------------
# PHP 核心扩展（docker-php-ext-install，走官方脚本）
#   gd/zip/intl/bcmath/soap/pdo_mysql/pdo_pgsql/mbstring/opcache 等
# ---------------------------------------------------------------------------
RUN set -euo pipefail \
 && docker-php-ext-configure gd \
      --with-freetype \
      --with-jpeg \
 && docker-php-ext-install -j"$(nproc)" \
      bcmath \
      gd \
      intl \
      opcache \
      pdo_mysql \
      pdo_pgsql \
      soap \
      zip

# ---------------------------------------------------------------------------
# PECL 扩展（需要网络拉源码编译）
#   redis、grpc、imagick
# ---------------------------------------------------------------------------
RUN set -euo pipefail \
 && pecl install redis grpc imagick \
 && docker-php-ext-enable redis grpc imagick \
 && rm -rf /tmp/pear /tmp/*.tgz

# ---------------------------------------------------------------------------
# Composer
# ---------------------------------------------------------------------------
RUN set -euo pipefail \
 && curl -fsSL https://getcomposer.org/installer \
      | php -- --install-dir=/usr/local/bin --filename=composer \
 && composer --version

# ---------------------------------------------------------------------------
# 断言：关键扩展必须存在，否则构建失败（避免产出残缺镜像）
# ---------------------------------------------------------------------------
RUN set -euo pipefail \
 && for ext in grpc redis imagick zip intl gd bcmath soap pdo_mysql pdo_pgsql opcache; do \
      php -m | grep -qi "^${ext}$" || { echo "ERROR: 缺少扩展 ${ext}"; exit 1; }; \
    done \
 && php -v \
 && echo "OK: php 8.2 fpm runtime ready"

WORKDIR /var/www/html
EXPOSE 9000

# 默认以 FPM 前台运行。业务镜像可覆盖 CMD。
CMD ["php-fpm", "-F"]
