# 按 lockfile 预装 node_modules。context 是业务仓根目录，只拷 package 三件套。
# 标签见 shared/docs/方案-Next基础镜像.md。由 build-deps.sh 构建。
#
#   deps-build   构建机架构（worker = amd64）：npm ci（含脚本），给 next build / prisma generate 用
#   deps-native  目标架构：npm ci --ignore-scripts && npm rebuild，给运行层的 node_modules
#
# 镜像里写入 /etc/moyoung-lockfile.sha256（package-lock.json 的完整 sha256）。
# 业务 Dockerfile 用它决定要不要再 npm ci。

ARG NODE_BUILD_IMAGE=node:26-bookworm
FROM ${NODE_BUILD_IMAGE} AS deps-build
WORKDIR /app
COPY package.json package-lock.json .npmrc ./
ARG LOCK_SHA=
RUN set -eu; \
    npm ci; \
    got=$(sha256sum package-lock.json | awk '{print $1}'); \
    echo "$got" > /etc/moyoung-lockfile.sha256; \
    if [ -n "$LOCK_SHA" ] && [ "$got" != "$LOCK_SHA" ]; then \
      echo "lockfile sha256=$got, expected $LOCK_SHA" >&2; \
      exit 1; \
    fi; \
    test -d node_modules/next

FROM ${NODE_BUILD_IMAGE} AS deps-native
WORKDIR /app
COPY package.json package-lock.json .npmrc ./
ARG LOCK_SHA=
ARG NATIVE_PACKAGES="better-sqlite3 sharp @prisma/engines"
RUN set -eu; \
    npm ci --ignore-scripts; \
    npm rebuild $NATIVE_PACKAGES; \
    node -e "require('better-sqlite3'); require('sharp'); console.log('native_ok', process.arch)"; \
    got=$(sha256sum package-lock.json | awk '{print $1}'); \
    echo "$got" > /etc/moyoung-lockfile.sha256; \
    if [ -n "$LOCK_SHA" ] && [ "$got" != "$LOCK_SHA" ]; then \
      echo "lockfile sha256=$got, expected $LOCK_SHA" >&2; \
      exit 1; \
    fi
