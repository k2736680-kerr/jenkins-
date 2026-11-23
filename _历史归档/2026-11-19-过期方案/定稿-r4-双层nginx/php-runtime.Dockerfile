# PHP 8.2 运行时基础镜像（定稿 2026-11-19 / r4）
#
# 内容：官方 php:8.2-fpm（Debian）+ 11 个扩展 + composer + nginx
# 策略：低频变更；业务镜像一律 FROM 本镜像
# 构建：必须在**原生架构**上构建，tag 带架构后缀
#   amd64 → worker-01~05（x86）      tag: 8.2-fpm-amd64
#   arm64 → 原生 arm64 机器          tag: 8.2-fpm-arm64
#   docker build -f php-runtime.Dockerfile -t $REG/php-runtime:8.2-fpm-<arch> .
#
# 升级方式：打新 tag（如 8.2-fpm2-amd64），不原地覆盖
# 禁止：写死业务代码、把构建期代理留在 ENV、在 qemu 下跨编
# 说明：不清理编译依赖（lib*-dev）。apt purge --auto-remove 会连带删掉
#       运行时库（如 libpq5），导致 pdo_pgsql 失效；体积代价可接受。

ARG BASE_IMAGE=docker.m.daocloud.io/library/php:8.2-fpm
FROM ${BASE_IMAGE}

ARG HTTP_PROXY=""
ARG HTTPS_PROXY=""
ARG NO_PROXY="localhost,127.0.0.1,10.0.0.0/8,172.16.0.0/12,192.168.0.0/16,.moyoung.com,.volces.com"
ARG APT_MIRROR=mirrors.aliyun.com

ENV DEBIAN_FRONTEND=noninteractive \
    TZ=Asia/Shanghai \
    COMPOSER_ALLOW_SUPERUSER=1 \
    COMPOSER_HOME=/tmp/composer

# ---------------------------------------------------------------------------
# 1) 系统包：编译依赖 + 运行时工具 + nginx
#    libpq-dev 必须有，否则 pdo_pgsql 编译失败
# ---------------------------------------------------------------------------
RUN set -euo pipefail \
 && export http_proxy="${HTTP_PROXY}" https_proxy="${HTTPS_PROXY}" no_proxy="${NO_PROXY}" \
 && echo 'Acquire::Retries "5";' > /etc/apt/apt.conf.d/80-retries \
 && if [ -n "${HTTP_PROXY}" ]; then \
      echo "Acquire::http::Proxy \"${HTTP_PROXY}\";"  > /etc/apt/apt.conf.d/99proxy; \
      echo "Acquire::https::Proxy \"${HTTPS_PROXY}\";" >> /etc/apt/apt.conf.d/99proxy; \
    fi \
 && if [ -f /etc/apt/sources.list.d/debian.sources ]; then \
      sed -i -e "s|deb.debian.org|${APT_MIRROR}|g" \
             -e "s|security.debian.org|${APT_MIRROR}|g" \
             /etc/apt/sources.list.d/debian.sources; \
    fi \
 && if [ -f /etc/apt/sources.list ]; then \
      sed -i -e "s|deb.debian.org|${APT_MIRROR}|g" \
             -e "s|security.debian.org|${APT_MIRROR}|g" \
             /etc/apt/sources.list; \
    fi \
 && ln -snf /usr/share/zoneinfo/${TZ} /etc/localtime && echo "${TZ}" > /etc/timezone \
 && apt-get update \
 && apt-get install -y --no-install-recommends \
      ca-certificates curl git unzip tzdata pkg-config \
      libzip-dev libicu-dev libpng-dev libjpeg62-turbo-dev libfreetype6-dev \
      libmagickwand-dev libxml2-dev libonig-dev libsodium-dev libpq-dev \
      libssl-dev zlib1g-dev \
      nginx \
 && rm -rf /var/lib/apt/lists/*

# ---------------------------------------------------------------------------
# 2) PHP 核心扩展
# ---------------------------------------------------------------------------
RUN set -euo pipefail \
 && docker-php-ext-configure gd --with-freetype --with-jpeg \
 && docker-php-ext-install -j"$(nproc)" \
      bcmath gd intl opcache pdo_mysql pdo_pgsql soap zip

# ---------------------------------------------------------------------------
# 3) PECL 扩展（< /dev/null：交互问询一律取默认值，避免构建挂住）
# ---------------------------------------------------------------------------
RUN set -euo pipefail \
 && pecl install redis grpc imagick < /dev/null \
 && docker-php-ext-enable redis grpc imagick \
 && rm -rf /tmp/pear /tmp/*.tgz

# ---------------------------------------------------------------------------
# 4) Composer
# ---------------------------------------------------------------------------
RUN set -euo pipefail \
 && curl -fsSL https://getcomposer.org/installer \
      | php -- --install-dir=/usr/local/bin --filename=composer \
 && composer --version

# ---------------------------------------------------------------------------
# 5) 断言：缺一个就失败，绝不产出残缺镜像
#
# 注意 opcache：php -m 里它的名字是「Zend OPcache」，不是「opcache」。
# 用 grep "^opcache$" 会误判为缺失，把好好的构建卡死。
# 所以断言分两组：普通扩展用精确匹配，opcache 单独用宽松匹配。
# ---------------------------------------------------------------------------
RUN set -euo pipefail \
 && for ext in grpc redis imagick zip intl gd bcmath soap pdo_mysql pdo_pgsql; do \
      php -m | grep -qi "^${ext}$" || { echo "ERROR: 缺少扩展 ${ext}"; php -m; exit 1; }; \
    done \
 && { php -m | grep -qi 'opcache' || { echo "ERROR: 缺少 opcache"; php -m; exit 1; }; } \
 && php -v | head -1 \
 && nginx -v \
 && echo "OK: php-runtime ready"

# ---------------------------------------------------------------------------
# 6) 清构建期代理 + 关掉发行版默认站点（nginx 站点配置由业务镜像提供）
# ---------------------------------------------------------------------------
RUN set -euo pipefail \
 && rm -f /etc/apt/apt.conf.d/99proxy \
 && { grep -rl '10\.0\.30\.155\|17887' /etc 2>/dev/null | grep -v '^/etc/hosts$' | xargs -r rm -f || true; } \
 && rm -f /etc/nginx/sites-enabled/default \
 && rm -rf /tmp/composer /root/.composer

WORKDIR /var/www/html
EXPOSE 9000

# 容器内以 root 运行（rootless 下映射为宿主 deploy）；
# root 跑 fpm master 必须带 -R，否则直接报错退出。
CMD ["php-fpm", "-F", "-R"]
