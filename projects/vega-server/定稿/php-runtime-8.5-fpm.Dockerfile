# PHP 8.5 FPM 基础镜像（amd64 / arm64 用同一份）
#
# 共享库里的位置：resources/php-runtime/8.5-fpm.Dockerfile
# 由 vega-server 等项目的流水线在勾选 BUILD_RUNTIME 时构建，见 发布方案.md §4。
# 产物：php-runtime:8.5-fpm-amd64、php-runtime:8.5-fpm-arm64
#
# 内容按现有 php-runtime:8.5-fpm-arm64 的 docker history 还原。
# 版本全部写死，两种架构打出来的 PHP 和扩展才一致。
#
# 2026-11-21：经 155 代理拉 deb.debian.org 返回 502，改用阿里云 apt 源，pecl 加重试。
FROM docker.m.daocloud.io/library/php:8.5.12-fpm

RUN set -eux; \
    sed -i 's#http://deb.debian.org#http://mirrors.aliyun.com#g' /etc/apt/sources.list.d/debian.sources; \
    echo 'Acquire::Retries "5";' > /etc/apt/apt.conf.d/80-retries; \
    apt-get update; \
    apt-get install -y --no-install-recommends \
        git unzip libzip-dev libicu-dev libpng-dev libjpeg62-turbo-dev libfreetype6-dev \
        libmagickwand-dev libxml2-dev libpq-dev libwebp-dev; \
    rm -rf /var/lib/apt/lists/*

RUN set -eux; \
    docker-php-ext-configure gd --with-freetype --with-jpeg --with-webp; \
    docker-php-ext-install -j"$(nproc)" bcmath gd intl pcntl pdo_mysql pdo_pgsql sockets soap zip

RUN set -eux; \
    for i in 1 2 3; do pecl install redis-6.3.0 && break; sleep 5; done; \
    for i in 1 2 3; do pecl install grpc-1.85.0 && break; sleep 5; done; \
    docker-php-ext-enable redis grpc; \
    rm -rf /tmp/pear /tmp/*.tgz

# PHP 8.5 上直接 pecl install imagick 会缺 *_arginfo.h，所以单独下载编译
RUN set -eux; \
    cd /tmp; \
    for i in 1 2 3; do pecl download imagick-3.8.1 && break; sleep 5; done; \
    tar -xzf imagick-3.8.1.tgz; \
    cd imagick-3.8.1; \
    touch Imagick_arginfo.h ImagickDraw_arginfo.h ImagickKernel_arginfo.h ImagickPixel_arginfo.h ImagickPixelIterator_arginfo.h; \
    phpize; ./configure; make -j"$(nproc)"; make install; \
    docker-php-ext-enable imagick; \
    cd /; rm -rf /tmp/imagick-3.8.1 /tmp/imagick-3.8.1.tgz

RUN set -eux; \
    curl -fsSL --retry 3 https://getcomposer.org/installer -o /tmp/composer-setup.php; \
    php /tmp/composer-setup.php --2 --install-dir=/usr/local/bin --filename=composer; \
    rm -f /tmp/composer-setup.php; \
    composer --version

# 缺一个扩展就让构建失败
RUN set -eux; \
    for ext in grpc redis imagick zip intl gd bcmath soap pdo_mysql pdo_pgsql pcntl sockets; do \
        php -m | grep -qi "^${ext}$" || { echo "ERROR: 缺少扩展 ${ext}"; exit 1; }; \
    done; \
    php -m | grep -qi opcache || { echo "ERROR: 缺少扩展 opcache"; exit 1; }; \
    php -r 'exit(!empty(gd_info()["WebP Support"]) ? 0 : 1);'; \
    php -v

WORKDIR /var/www/html
EXPOSE 9000
CMD ["php-fpm", "--nodaemonize"]
