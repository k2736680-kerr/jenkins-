# vega-server 应用镜像（定稿 2026-11-19 / r18 单容器 + supervisor）
#
# 放业务仓：docker/8.5-fpm/Dockerfile（业务仓通常只交这一份）
# 同目录其它文件由共享库 materialize 兜底，构建前写入，不必进业务 git。
#
# ── 形态：单容器 = nginx + php-fpm + 应用代码 ───────────────────────
#   一个应用部署一个这样的容器，对外暴露 80。
#   统一网关做 HTTP 转发；不要为每个 PHP 服务再单独起 nginx 容器。
#
# ── 进程管理：supervisor（已在正式机 rootless 验证）────────────────
#   不用 systemd：rootless Docker 下 systemd 因 RLIMIT_CORE 起不来。
#   入口三件事：
#     1) 启动 nginx + php-fpm（FastCGI 127.0.0.1:9000）
#     2) 任一 FATAL → fatal-watchdog → 容器退出 → Docker 重启
#     3) docker stop 时 supervisor 转发信号给两个进程
#
# ── 日志 ──────────────────────────────────────────────────────────
#   Laravel：LOG_CHANNEL=stderr
#   nginx / php-fpm / supervisor → stdout/stderr → Docker → OTel

ARG RUNTIME_IMAGE=moyoung-cn-guangzhou.cr.volces.com/service/php-runtime:8.5-fpm-arm64
FROM ${RUNTIME_IMAGE}

ENV DEBIAN_FRONTEND=noninteractive

ARG HTTP_PROXY=""
ARG HTTPS_PROXY=""
RUN set -eux; \
    export http_proxy="${HTTP_PROXY}" https_proxy="${HTTPS_PROXY}"; \
    if [ -n "${HTTP_PROXY}" ]; then \
      printf 'Acquire::http::Proxy "%s";\nAcquire::https::Proxy "%s";\n' \
        "${HTTP_PROXY}" "${HTTPS_PROXY}" > /etc/apt/apt.conf.d/99proxy; \
    fi; \
    apt-get update; \
    apt-get install -y --no-install-recommends nginx supervisor; \
    rm -f /etc/apt/apt.conf.d/99proxy; \
    rm -rf /var/lib/apt/lists/*; \
    nginx -v; \
    supervisord --version

WORKDIR /var/www/html

ARG PREBUILT_VENDOR=0
COPY composer.json composer.lock ./

# 交叉编译时流水线在宿主机预装 vendor，并传 PREBUILT_VENDOR=1，避免在 qemu 里再跑一遍 composer
RUN set -eux; \
    if [ "${PREBUILT_VENDOR}" = "1" ]; then \
      echo "PREBUILT_VENDOR=1, skip composer in image"; \
    else \
      composer install \
        --no-dev \
        --no-scripts \
        --no-interaction \
        --prefer-dist \
        --optimize-autoloader; \
    fi

COPY . .

RUN set -eux; \
    mkdir -p storage/framework/cache storage/framework/sessions \
             storage/framework/views storage/logs storage/app/public bootstrap/cache; \
    # --no-dev 不含 Ignition；清掉宿主机/上下文带进来的 packages.php，避免 discover 去加载开发包
    rm -f bootstrap/cache/*.php; \
    php artisan package:discover --ansi

RUN set -eux; \
    rm -rf public/storage; \
    ln -s ../storage/app/public public/storage; \
    chown -R root:root storage bootstrap/cache

COPY docker/8.5-fpm/php-fpm.conf       /usr/local/etc/php-fpm.d/zzz-app.conf
COPY docker/8.5-fpm/nginx.conf         /etc/nginx/nginx.conf
COPY docker/8.5-fpm/default.conf       /etc/nginx/conf.d/default.conf
COPY docker/8.5-fpm/supervisord.conf   /etc/supervisor/supervisord.conf
COPY docker/8.5-fpm/start-container    /usr/local/bin/start-container
COPY docker/8.5-fpm/fatal-watchdog     /usr/local/bin/fatal-watchdog
RUN chmod 755 /usr/local/bin/start-container /usr/local/bin/fatal-watchdog \
 && rm -f /etc/nginx/sites-enabled/default \
 && rm -rf /etc/supervisor/conf.d

USER 0:0

EXPOSE 80
ENTRYPOINT ["/bin/bash", "/usr/local/bin/start-container"]
