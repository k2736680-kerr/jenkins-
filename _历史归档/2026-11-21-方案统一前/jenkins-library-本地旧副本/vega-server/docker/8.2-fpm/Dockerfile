# vega-server 运行时镜像（标准模式：只跑 PHP-FPM，nginx 由独立容器提供）
#
# 依据：官方 php:8.2-fpm 镜像已有完整 PHP 与 FPM，
# 不需要再用 Ubuntu + Ondřej PPA 装一遍（那条路在 qemu/arm64 下极慢且易失败）。
#
# rootless 部署要点：
#   FPM master 由 root 启动，worker 也强制为 root（zz-rootless.conf + -R）。
#   容器内 0:0 经 rootless 映射为宿主机 deploy，挂载目录只需归 deploy 所有。
FROM docker.m.daocloud.io/library/php:8.2-fpm

# 构建期代理：只在构建阶段生效，绝不写进最终镜像 ENV。
# 否则运行时 gRPC/HTTP 客户端会把内网地址（如 host.docker.internal:9509）也发给代理。
ARG HTTP_PROXY=""
ARG HTTPS_PROXY=""
ARG NO_PROXY="localhost,127.0.0.1,10.0.0.0/8,172.16.0.0/12,192.168.0.0/16,.moyoung.com,.volces.com"

ENV DEBIAN_FRONTEND=noninteractive \
    TZ=Asia/Shanghai \
    COMPOSER_ALLOW_SUPERUSER=1 \
    COMPOSER_HOME=/tmp/composer \
    APP_HOME=/var/www/html

WORKDIR ${APP_HOME}

# 基础扩展：官方镜像已含 mysql/pdo/opcache 等常用项；
# 这里补 vega 实际依赖的 gd/imagick/zip/intl/bcmath/soap/redis/grpc。
# 用阿里云 apt 源（含 arm64 的 ports），并给 apt 显式配代理。
RUN set -euo pipefail \
 && export http_proxy="${HTTP_PROXY}" https_proxy="${HTTPS_PROXY}" no_proxy="${NO_PROXY}" \
 && export HTTP_PROXY="${HTTP_PROXY}" HTTPS_PROXY="${HTTPS_PROXY}" NO_PROXY="${NO_PROXY}" \
 && echo 'Acquire::Retries "5";' > /etc/apt/apt.conf.d/80-retries \
 && if [ -n "${HTTP_PROXY}" ]; then \
      echo "Acquire::http::Proxy \"${HTTP_PROXY}\";" > /etc/apt/apt.conf.d/99proxy; \
      echo "Acquire::https::Proxy \"${HTTPS_PROXY}\";" >> /etc/apt/apt.conf.d/99proxy; \
    fi \
 && if [ -f /etc/apt/sources.list.d/debian.sources ]; then \
      sed -i -e 's|deb.debian.org|mirrors.aliyun.com|g' \
             -e 's|security.debian.org|mirrors.aliyun.com|g' \
             /etc/apt/sources.list.d/debian.sources; \
    fi \
 && apt-get update \
 && apt-get install -y --no-install-recommends \
      ca-certificates curl git unzip libzip-dev libicu-dev libpng-dev libjpeg62-turbo-dev \
      libfreetype6-dev libmagickwand-dev libxml2-dev libonig-dev \
 && docker-php-ext-configure gd --with-freetype --with-jpeg \
 && docker-php-ext-install -j"$(nproc)" gd zip intl bcmath soap \
 && yes '' | pecl install redis grpc imagick \
 && docker-php-ext-enable redis grpc imagick \
 && apt-get clean \
 && rm -rf /var/lib/apt/lists/* /tmp/* /var/tmp/*

# 依赖来源二选一：
#   PREBUILT_VENDOR=1：宿主机已在原生架构装好 vendor 并随上下文拷入，直接复用（跨架构构建用，快）
#   否则：在镜像内 composer install（原生架构构建用）
ARG PREBUILT_VENDOR=0
ARG COMPOSER_TIMEOUT=900
ENV COMPOSER_PROCESS_TIMEOUT=${COMPOSER_TIMEOUT} \
    COMPOSER_MAX_PARALLEL_HTTP=4

COPY . ${APP_HOME}

RUN set -euo pipefail \
 && export http_proxy="${HTTP_PROXY}" https_proxy="${HTTPS_PROXY}" no_proxy="${NO_PROXY}" \
 && export HTTP_PROXY="${HTTP_PROXY}" HTTPS_PROXY="${HTTPS_PROXY}" NO_PROXY="${NO_PROXY}" \
 && if [ "${PREBUILT_VENDOR}" = "1" ] && [ -f vendor/autoload.php ]; then \
      echo "use prebuilt vendor (skip composer install)"; \
      composer dump-autoload -o --no-interaction --no-scripts \
        --ignore-platform-reqs >/dev/null 2>&1 || true; \
    else \
      echo "composer install inside image"; \
      composer config -g repos.packagist composer https://mirrors.aliyun.com/composer/; \
      composer config -g github-protocols https; \
      composer config -g process-timeout ${COMPOSER_TIMEOUT}; \
      composer install --no-interaction --prefer-dist --no-dev --optimize-autoloader \
        --ignore-platform-reqs --no-progress; \
    fi \
 && mkdir -p storage/framework/{cache,sessions,views} storage/logs bootstrap/cache \
 && chown -R root:root storage bootstrap/cache \
 && rm -rf /tmp/composer /root/.composer/cache

# FPM 以 root 跑 worker（-R），并覆盖官方默认的 www-data。
COPY docker/8.2-fpm/zz-rootless.conf /usr/local/etc/php-fpm.d/zz-rootless.conf
COPY docker/8.2-fpm/start-container /usr/local/bin/start-container
RUN chmod +x /usr/local/bin/start-container \
 && { php -m | grep -qi '^grpc$' && echo "OK: grpc loaded" \
      || { echo "ERROR: grpc 扩展未加载，表盘市场等页面会 500"; exit 1; }; } \
 && rm -f /etc/apt/apt.conf.d/99proxy

# 清掉构建期代理残留，保证运行时 gRPC 直连内网服务
RUN set -euo pipefail \
 && { grep -rl '17887' /etc/apt 2>/dev/null | xargs -r rm -f || true; } \
 && echo "proxy config cleared"

USER 0:0

EXPOSE 9000
ENTRYPOINT ["start-container"]
CMD ["php-fpm", "-F", "-R"]
