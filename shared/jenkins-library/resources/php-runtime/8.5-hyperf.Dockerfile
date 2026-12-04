# php-runtime:8.5-hyperf-{amd64,arm64}
# 基于 php-runtime:8.5-fpm-${TARGETARCH}，补 swoole（Hyperf / gRPC 服务用）。
# 现有 8.5-hyperf-arm64 的 docker history 还原；本文件用于补 amd64（arm64 已有，可不重打）。
#
# 构建示例（worker，原生 amd64）：
#   REG=moyoung-cn-guangzhou.cr.volces.com/service/php-runtime
#   docker buildx build --platform linux/amd64 \
#     -f resources/php-runtime/8.5-hyperf.Dockerfile \
#     --build-arg TARGETARCH=amd64 \
#     -t $REG:8.5-hyperf-amd64 --push .

ARG TARGETARCH
FROM moyoung-cn-guangzhou.cr.volces.com/service/php-runtime:8.5-fpm-${TARGETARCH}

# pecl 编译 swoole 需要头文件；fpm 基础层未必还留着 libssl-dev 等
RUN set -eux; \
    sed -i "s#http://deb.debian.org#http://mirrors.aliyun.com#g" /etc/apt/sources.list.d/debian.sources 2>/dev/null || true; \
    echo "Acquire::Retries \"5\";" > /etc/apt/apt.conf.d/80-retries; \
    apt-get update; \
    apt-get install -y --no-install-recommends \
        $PHPIZE_DEPS \
        libssl-dev \
        libcurl4-openssl-dev \
        libc-ares-dev \
        libbrotli-dev \
        libpq-dev; \
    rm -rf /var/lib/apt/lists/*

RUN set -eux; \
    for i in 1 2 3; do pecl install swoole-6.2.2 && break; sleep 5; done; \
    docker-php-ext-enable swoole; \
    { \
        echo "swoole.use_shortname=Off"; \
        echo "grpc.enable_fork_support=1"; \
    } > /usr/local/etc/php/conf.d/zz-hyperf.ini; \
    php -m | grep -qx swoole; \
    php --ri swoole | head -20

WORKDIR /var/www/html
EXPOSE 9507
STOPSIGNAL SIGTERM
CMD ["php", "bin/hyperf.php", "start"]
