# 应用镜像（所有 PHP 项目共用，2026-11-21）
#
# 由共享库在构建前写入业务仓 docker/<phpVersion>-fpm/，覆盖业务仓里的旧文件。
# start-container / php-fpm.conf / nginx.conf / default.conf 同样由共享库写入。
# 流程和原因见 projects/vega-server/发布方案.md §5。
#
# ── 形态：单容器 = nginx + php-fpm + 应用代码 ───────────────────────
#   一个应用 = 一个容器，对外暴露 80。
#   统一网关做 HTTP 转发；**不要**为每个 PHP 服务单独起 nginx 容器。
#
# ── 进程管理：纯 bash（wait -n）─────────────────────────────────────
#   - systemd 不可用：rootless Docker 下拿不到 cgroup
#   - supervisor 太重：两个进程不需要额外的包 + 配置 + watchdog
#   - start-container 用 wait -n 监控两个进程，任一退出容器即退出
#
# ── 日志 ───────────────────────────────────────────────────────────
#   nginx   → /dev/stdout + /dev/stderr
#   php-fpm → /proc/self/fd/2
#   Laravel → LOG_CHANNEL=stderr（compose 里设）
#   全部进 Docker json-file → OTel Collector

# RUNTIME_IMAGE 必须由流水线传入（带架构后缀），不给默认值，不靠 TARGETARCH 猜。
ARG RUNTIME_IMAGE
FROM ${RUNTIME_IMAGE}

ENV DEBIAN_FRONTEND=noninteractive

# ── 只装 nginx ─────────────────────────────────────────────────────
ARG HTTP_PROXY=""
ARG HTTPS_PROXY=""
RUN set -eux; \
    export http_proxy="${HTTP_PROXY}" https_proxy="${HTTPS_PROXY}"; \
    if [ -n "${HTTP_PROXY}" ]; then \
      printf 'Acquire::http::Proxy "%s";\nAcquire::https::Proxy "%s";\n' \
        "${HTTP_PROXY}" "${HTTPS_PROXY}" > /etc/apt/apt.conf.d/99proxy; \
    fi; \
    apt-get update; \
    apt-get install -y --no-install-recommends nginx; \
    rm -f /etc/apt/apt.conf.d/99proxy; \
    rm -rf /var/lib/apt/lists/*; \
    nginx -v

WORKDIR /var/www/html

# ── 依赖层 ─────────────────────────────────────────────────────────
# composer.json/lock 不变时命中缓存，改代码不触发 composer 重跑。
#
# PREBUILT_VENDOR=1：跨架构构建时流水线在宿主机原生架构装好 vendor，
#   随构建上下文带入，避免在 qemu 里再跑一遍 composer（慢 5 倍以上）。
#
# --no-scripts 必须：此时镜像里还没有 artisan，
#   Laravel 的 post-autoload-dump 会执行 artisan package:discover 并失败。
ARG PREBUILT_VENDOR=0
COPY composer.json composer.lock ./

RUN set -eux; \
    if [ "${PREBUILT_VENDOR}" = "1" ] && [ -f vendor/autoload.php ]; then \
      echo "PREBUILT_VENDOR=1，跳过 composer install"; \
    else \
      composer install \
        --no-dev \
        --no-scripts \
        --no-interaction \
        --prefer-dist \
        --optimize-autoloader; \
    fi

# ── 代码层 ─────────────────────────────────────────────────────────
COPY . .

RUN set -eux; \
    mkdir -p storage/framework/cache storage/framework/sessions \
             storage/framework/views storage/logs storage/app/public bootstrap/cache; \
    # --no-dev 不含 Ignition；清掉上下文带进来的 packages.php，避免 discover 加载开发包
    rm -f bootstrap/cache/*.php; \
    php artisan package:discover --ansi

# ── 上传目录软链 ───────────────────────────────────────────────────
# 单容器下 nginx 和 php 同一文件系统，软链建一处即可
RUN set -eux; \
    rm -rf public/storage; \
    ln -s ../storage/app/public public/storage; \
    chown -R root:root storage bootstrap/cache

# ── 配置与入口 ─────────────────────────────────────────────────────
COPY docker/8.5-fpm/php-fpm.conf    /usr/local/etc/php-fpm.d/zzz-app.conf
COPY docker/8.5-fpm/nginx.conf      /etc/nginx/nginx.conf
COPY docker/8.5-fpm/default.conf    /etc/nginx/conf.d/default.conf
COPY docker/8.5-fpm/start-container /usr/local/bin/start-container
RUN chmod 755 /usr/local/bin/start-container \
 && rm -f /etc/nginx/sites-enabled/default

# rootless 部署：容器内 root → rootless 映射为宿主 deploy
USER 0:0

EXPOSE 80
ENTRYPOINT ["/bin/bash", "/usr/local/bin/start-container"]