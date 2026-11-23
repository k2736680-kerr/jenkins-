# PHP 8.5 FPM 运行时基础镜像（amd64 / arm64 通用）
# 按 php-runtime:8.5-fpm-arm64 的 docker history 还原，用于补 amd64 版本。
# 由 Jenkins 任务 php-runtime-build 在 worker-03（x86）原生构建：
#   php-runtime:8.5-fpm-amd64，再与 8.5-fpm-arm64 合成多架构标签 php-runtime:8.5-fpm
FROM docker.m.daocloud.io/library/php:8.5.12-fpm

RUN set -eux; \
    apt-get update; \
    apt-get install -y --no-install-recommends \
        git unzip libzip-dev libicu-dev libpng-dev libjpeg62-turbo-dev libfreetype6-dev \
        libmagickwand-dev libxml2-dev libpq-dev libwebp-dev; \
    rm -rf /var/lib/apt/lists/*

RUN set -eux; \
    docker-php-ext-configure gd --with-freetype --with-jpeg --with-webp; \
    docker-php-ext-install -j"$(nproc)" bcmath gd intl pcntl pdo_mysql pdo_pgsql sockets soap zip

RUN set -eux; \
    pecl install redis-6.3.0 grpc-1.85.0; \
    docker-php-ext-enable redis grpc; \
    rm -rf /tmp/pear /tmp/*.tgz

RUN set -eux; \
    cd /tmp; \
    pecl download imagick-3.8.1; \
    tar -xzf imagick-3.8.1.tgz; \
    cd imagick-3.8.1; \
    touch Imagick_arginfo.h ImagickDraw_arginfo.h ImagickKernel_arginfo.h ImagickPixel_arginfo.h ImagickPixelIterator_arginfo.h; \
    phpize; ./configure; make -j"$(nproc)"; make install; \
    docker-php-ext-enable imagick; \
    cd /; rm -rf /tmp/imagick-3.8.1 /tmp/imagick-3.8.1.tgz

RUN set -eux; \
    curl -fsSL https://getcomposer.org/installer | php -- --install-dir=/usr/local/bin --filename=composer; \
    composer --version

RUN set -eux; \
    for ext in grpc redis imagick zip intl gd bcmath soap pdo_mysql pdo_pgsql pcntl sockets; do \
        php -m | grep -qi "^${ext}$" || { echo "ERROR: 缺少扩展 ${ext}"; exit 1; }; \
    done; \
    php -m | grep -qi opcache || { echo "ERROR: 缺少扩展 opcache"; exit 1; }; \
    php -r 'exit(!empty(gd_info()["WebP Support"]) ? 0 : 1);'; \
    php -v; echo "OK: php 8.5 fpm runtime ready"

WORKDIR /var/www/html
EXPOSE 9000
CMD ["php-fpm", "-F"]
