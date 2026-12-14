#!/bin/sh
# 只读检查 build worker 是否符合 shared/docs/节点说明-build-worker.md 第 1 节。
# 缺的打 MISS，齐的打 OK。不安装、不拉取、不改配置。
set -u

ok() { echo "OK   $1"; }
miss() { echo "MISS $1"; }

if [ -r /etc/docker/daemon.json ] && grep -q '"registry-mirrors"' /etc/docker/daemon.json; then
    mirrors=$(sed -n '/"registry-mirrors"/,/]/p' /etc/docker/daemon.json | grep -o 'https\?://[^"]*')
    if [ -n "$mirrors" ]; then
        ok "registry-mirrors"
        echo "$mirrors" | sed 's/^/    /'
    else
        miss "registry-mirrors"
    fi
else
    miss "registry-mirrors"
fi

if [ -x /usr/libexec/docker/cli-plugins/docker-buildx ] || [ -x /usr/local/lib/docker/cli-plugins/docker-buildx ]; then
    ok "buildx"
else
    miss "buildx"
fi

for pkg in qemu-user-static binfmt-support; do
    if dpkg -s "$pkg" >/dev/null 2>&1; then
        ok "$pkg"
    else
        miss "$pkg"
    fi
done

check_image() {
    if docker image inspect "$1" >/dev/null 2>&1; then
        ok "$1"
    else
        miss "$1"
    fi
}

check_image golang:1.26.1
check_image golang:1.27.4
check_image moyoung-cn-guangzhou.cr.volces.com/service/go-runtime:alpine3.20-r4-amd64
check_image moyoung-cn-guangzhou.cr.volces.com/service/go-runtime:alpine3.20-r4-arm64
check_image moyoung-cn-guangzhou.cr.volces.com/service/php-ci:composer2-r1-amd64
check_image moyoung-cn-guangzhou.cr.volces.com/service/php-runtime:8.5-fpm-nginx-amd64
check_image moyoung-cn-guangzhou.cr.volces.com/service/php-runtime:8.5-fpm-nginx-arm64
check_image moyoung-cn-guangzhou.cr.volces.com/service/php-runtime:8.5-fpm-nginx-jre17-amd64
check_image moyoung-cn-guangzhou.cr.volces.com/service/php-runtime:8.5-hyperf-amd64
check_image moyoung-cn-guangzhou.cr.volces.com/service/php-runtime:8.5-hyperf-arm64
# Next：方案-Next基础镜像.md。r1 还没推进火山仓时，下面 4 条 MISS 是预期。
check_image moyoung-cn-guangzhou.cr.volces.com/service/node-build:26-bookworm-r1-amd64
check_image moyoung-cn-guangzhou.cr.volces.com/service/node-build:26-bookworm-r1-arm64
check_image moyoung-cn-guangzhou.cr.volces.com/service/node-runtime:26-bookworm-slim-r1-amd64
check_image moyoung-cn-guangzhou.cr.volces.com/service/node-runtime:26-bookworm-slim-r1-arm64

for tool in curl git sha256sum gzip tar; do
    if command -v "$tool" >/dev/null 2>&1; then
        ok "$tool"
    else
        miss "$tool"
    fi
done
