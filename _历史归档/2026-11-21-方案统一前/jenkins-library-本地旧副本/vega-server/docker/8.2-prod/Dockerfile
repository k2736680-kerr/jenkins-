# vega-server：Ubuntu 22.04（daoCloud library）+ Ondřej PHP 8.2。
# USTC 反代在构建机 DNS 解析失败；回到 launchpad + apt 重试。
# msgpack 单独装且必须用 { ...||... }，避免主 PHP 安装失败被 || 吞掉。
FROM docker.m.daocloud.io/library/ubuntu:22.04

SHELL ["/bin/bash", "-c"]

# 构建机不能直连外网，所有出网统一走 155 代理（由流水线 --build-arg 传入）。
# 注意：代理只能在构建期有效，绝不能留在最终镜像的 ENV 里。
# 否则运行时的 gRPC/HTTP 客户端会把内网地址（如 host.docker.internal:9509）也发给代理，
# 表现为 "failed to connect to all addresses ... 10.0.30.155:17887: Socket closed"。
ARG HTTP_PROXY=""
ARG HTTPS_PROXY=""
ARG NO_PROXY="localhost,127.0.0.1,10.0.0.0/8,172.16.0.0/12,192.168.0.0/16,.moyoung.com,.volces.com"

ENV DEBIAN_FRONTEND=noninteractive \
    TZ=Asia/Shanghai \
    COMPOSER_ALLOW_SUPERUSER=1 \
    COMPOSER_HOME=/tmp/composer \
    APP_HOME=/var/www/html

WORKDIR ${APP_HOME}

RUN set -euo pipefail \
 && export http_proxy="${HTTP_PROXY}" https_proxy="${HTTPS_PROXY}" no_proxy="${NO_PROXY}" \
 && export HTTP_PROXY="${HTTP_PROXY}" HTTPS_PROXY="${HTTPS_PROXY}" NO_PROXY="${NO_PROXY}" \
 && echo 'Acquire::Retries "5";' > /etc/apt/apt.conf.d/80-retries \
 && if [ -n "${HTTP_PROXY}" ]; then \
      echo "Acquire::http::Proxy \"${HTTP_PROXY}\";" > /etc/apt/apt.conf.d/99proxy; \
      echo "Acquire::https::Proxy \"${HTTPS_PROXY}\";" >> /etc/apt/apt.conf.d/99proxy; \
    fi \
 && if [ -f /etc/apt/sources.list ]; then \
      sed -i \
        -e 's|http://archive.ubuntu.com/ubuntu|http://mirrors.aliyun.com/ubuntu|g' \
        -e 's|http://security.ubuntu.com/ubuntu|http://mirrors.aliyun.com/ubuntu|g' \
        -e 's|http://ports.ubuntu.com/ubuntu-ports|http://mirrors.aliyun.com/ubuntu-ports|g' \
        -e 's|http://ports.ubuntu.com|http://mirrors.aliyun.com/ubuntu-ports|g' \
        /etc/apt/sources.list; \
    fi \
 && if [ -f /etc/apt/sources.list.d/ubuntu.sources ]; then \
      sed -i \
        -e 's|http://archive.ubuntu.com/ubuntu|http://mirrors.aliyun.com/ubuntu|g' \
        -e 's|http://security.ubuntu.com/ubuntu|http://mirrors.aliyun.com/ubuntu|g' \
        -e 's|http://ports.ubuntu.com/ubuntu-ports|http://mirrors.aliyun.com/ubuntu-ports|g' \
        -e 's|http://ports.ubuntu.com|http://mirrors.aliyun.com/ubuntu-ports|g' \
        /etc/apt/sources.list.d/ubuntu.sources; \
    fi \
 && ln -snf /usr/share/zoneinfo/$TZ /etc/localtime && echo $TZ > /etc/timezone \
 && apt-get update \
 && apt-get install -y --no-install-recommends \
      ca-certificates curl gnupg unzip git nginx \
 && mkdir -p /etc/apt/keyrings \
 && curl -fsSL 'https://keyserver.ubuntu.com/pks/lookup?op=get&search=0x14aa40ec0831756756d7f66c4f4ea0aae5267a6c' \
      | gpg --dearmor -o /etc/apt/keyrings/ppa_ondrej_php.gpg \
 && echo "deb [signed-by=/etc/apt/keyrings/ppa_ondrej_php.gpg] https://ppa.launchpadcontent.net/ondrej/php/ubuntu jammy main" \
      > /etc/apt/sources.list.d/ppa_ondrej_php.list \
 && echo "--- arch ---" && dpkg --print-architecture \
 && apt-get update \
 && apt-get install -y --no-install-recommends \
      php8.2-cli php8.2-fpm \
      php8.2-mysql php8.2-pgsql php8.2-sqlite3 php8.2-gd php8.2-imagick \
      php8.2-curl php8.2-mbstring php8.2-xml php8.2-zip php8.2-bcmath \
      php8.2-soap php8.2-intl php8.2-readline php8.2-redis \
      php8.2-igbinary php8.2-grpc \
 && { apt-get install -y --no-install-recommends php8.2-msgpack \
      || echo "WARN: php8.2-msgpack skipped (optional for redis serializer)"; } \
 && php -v | grep -F '8.2' \
 && { php -m | grep -qi '^grpc$' && echo "OK: grpc loaded" \
      || { echo "ERROR: php8.2-grpc 未加载，表盘市场等 gRPC 页面会 500"; exit 1; }; } \
 && curl -fsSL https://mirrors.aliyun.com/composer/composer.phar -o /usr/bin/composer \
 && chmod +x /usr/bin/composer \
 && apt-get clean \
 && rm -rf /var/lib/apt/lists/* /tmp/* /var/tmp/*

COPY . ${APP_HOME}

# 依赖来源二选一：
#   PREBUILT_VENDOR=1：宿主机已在 x86 上装好 vendor 并随上下文拷入，直接复用（跨架构构建用，快）
#   否则：在镜像内 composer install（原生架构构建用）
ARG PREBUILT_VENDOR=0
ARG COMPOSER_TIMEOUT=900
ENV COMPOSER_PROCESS_TIMEOUT=${COMPOSER_TIMEOUT} \
    COMPOSER_MAX_PARALLEL_HTTP=4 \
    COMPOSER_ALLOW_SUPERUSER=1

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
      ( composer install --no-interaction --prefer-dist --no-dev --optimize-autoloader \
          --ignore-platform-reqs --no-progress \
        || ( echo "WARN: composer install failed, retry once" \
             && sleep 5 \
             && composer install --no-interaction --prefer-source --no-dev --optimize-autoloader \
                --ignore-platform-reqs --no-progress ) ); \
    fi \
 && mkdir -p storage/framework/{cache,sessions,views} storage/logs bootstrap/cache \
 && chown -R root:root storage bootstrap/cache \
 && rm -rf /tmp/composer /root/.composer/cache

# 关键：清掉构建期代理配置，保证运行时 gRPC 直连内网服务（不清会导致连到 17887 代理）
RUN set -euo pipefail \
 && rm -f /etc/apt/apt.conf.d/99proxy \
 && { grep -rl '10.0.30.155\|17887' /etc 2>/dev/null | grep -v '^/etc/hosts$' | xargs -r rm -f || true; } \
 && echo "proxy env cleared: HTTP_PROXY=[${HTTP_PROXY:-unset}]"
COPY docker/8.2-prod/nginx/nginx.conf /etc/nginx/nginx.conf
COPY docker/8.2-prod/nginx/sites-enabled/default.conf /etc/nginx/sites-available/vega.conf
COPY docker/8.2-prod/php/fpm/pool.d/www.conf /etc/php/8.2/fpm/pool.d/www.conf
COPY docker/8.2-prod/start-container /usr/local/bin/start-container
RUN chmod +x /usr/local/bin/start-container \
 && mkdir -p /run/php /var/log/nginx /data/logs/nginx \
 && chown root:root /run/php \
 && rm -f /etc/nginx/sites-enabled/* \
 && ln -sf /etc/nginx/sites-available/vega.conf /etc/nginx/sites-enabled/vega.conf

# rootless 部署：容器内统一以 root 运行，rootless 把它映射为宿主机 deploy。
# 配合 compose 的 user: "0:0"，挂载目录只需归 deploy 所有即可读写。
USER 0:0

EXPOSE 80
ENTRYPOINT ["start-container"]
