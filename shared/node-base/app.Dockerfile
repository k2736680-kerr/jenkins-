# Next.js 业务镜像样板（moy-requestly 的三阶段，接到 node-build / deps 上）。
# 拷进业务仓根目录 Dockerfile。说明：shared/docs/方案-Next基础镜像.md
#
# 默认仍是公共 node，基础镜像没推进火山仓之前现有构建照旧能跑。
# 烤好之后只改下面带「发布后」注释的那几行默认值。
#
# CI：nextjsCdPipeline 读第一处「ARG NODE_IMAGE=」。必须是具体镜像名，不能写 ${TARGETARCH}。
# 烤好 node-build 后，优先在 Jenkinsfile 写 image: '…/node-build:26-bookworm-r1-amd64'，不要改这一行去带架构变量。

ARG NODE_IMAGE=node:26-bookworm
ARG NODE_RUNTIME_IMAGE=node:26-bookworm-slim
ARG TARGETARCH
# 发布后：moyoung-cn-guangzhou.cr.volces.com/service/node-build:26-bookworm-r1-${TARGETARCH}
ARG NODE_BUILD_IMAGE=${NODE_IMAGE}
# 发布后：…/node-runtime:26-bookworm-slim-r1-${TARGETARCH}
# （若上面 NODE_RUNTIME_IMAGE 已改成带 ${TARGETARCH} 的私有标签，下一行不用再改）
ARG NODE_DEPS_BUILD_IMAGE=${NODE_BUILD_IMAGE}
# 发布后：…/moy-requestly-deps:build-<lock12>-r1-amd64
# 只有 amd64。next build 在构建机架构，不跟正式服 arm64 走。
ARG NODE_DEPS_NATIVE_IMAGE=${NODE_BUILD_IMAGE}
# 发布后：…/moy-requestly-deps:native-<lock12>-r1-${TARGETARCH}

# 源码变了，这一阶段的 npm run build 省不掉。省掉的是 apt 和（deps 对得上时）npm ci。
FROM --platform=$BUILDPLATFORM ${NODE_DEPS_BUILD_IMAGE} AS build
WORKDIR /app
RUN set -eux; \
    if command -v g++ >/dev/null 2>&1; then \
      echo "toolchain prebaked"; \
    else \
      if [ -f /etc/apt/sources.list.d/debian.sources ]; then \
        sed -i 's/deb.debian.org/mirrors.aliyun.com/g; s/security.debian.org/mirrors.aliyun.com/g' /etc/apt/sources.list.d/debian.sources; \
      fi; \
      if [ -f /etc/apt/sources.list ]; then \
        sed -i 's/deb.debian.org/mirrors.aliyun.com/g; s/security.debian.org/mirrors.aliyun.com/g' /etc/apt/sources.list; \
      fi; \
      apt-get update; \
      apt-get install -y --no-install-recommends python3 make g++; \
      rm -rf /var/lib/apt/lists/*; \
    fi
COPY package.json package-lock.json .npmrc ./
RUN set -eu; \
    stamp=/etc/moyoung-lockfile.sha256; \
    if [ -d node_modules/next ] && [ -f "$stamp" ]; then \
      got=$(sha256sum package-lock.json | awk '{print $1}'); \
      want=$(cat "$stamp"); \
      if [ "$got" = "$want" ]; then \
        echo "deps prebaked $got"; \
      else \
        echo "lockfile != deps image, npm ci"; \
        npm ci; \
      fi; \
    else \
      echo "no prebaked deps, npm ci"; \
      npm ci; \
    fi
COPY . .
ENV DATABASE_URL=file:/data/moy-requestly/dev.db
RUN npm run build \
    && rm -rf node_modules

# 目标架构的 native 模块。正式 arm64 在 deps 镜像里已经编好就只核对 lock，不再 qemu npm ci。
FROM ${NODE_DEPS_NATIVE_IMAGE} AS native
WORKDIR /app
RUN set -eux; \
    if command -v g++ >/dev/null 2>&1; then \
      echo "toolchain prebaked"; \
    else \
      if [ -f /etc/apt/sources.list.d/debian.sources ]; then \
        sed -i 's/deb.debian.org/mirrors.aliyun.com/g; s/security.debian.org/mirrors.aliyun.com/g' /etc/apt/sources.list.d/debian.sources; \
      fi; \
      if [ -f /etc/apt/sources.list ]; then \
        sed -i 's/deb.debian.org/mirrors.aliyun.com/g; s/security.debian.org/mirrors.aliyun.com/g' /etc/apt/sources.list; \
      fi; \
      apt-get update; \
      apt-get install -y --no-install-recommends python3 make g++; \
      rm -rf /var/lib/apt/lists/*; \
    fi
COPY package.json package-lock.json .npmrc ./
ARG NATIVE_PACKAGES="better-sqlite3 sharp @prisma/engines"
RUN set -eu; \
    stamp=/etc/moyoung-lockfile.sha256; \
    rebuild() { \
      npm ci --ignore-scripts; \
      npm rebuild $NATIVE_PACKAGES; \
      node -e "require('better-sqlite3'); require('sharp'); console.log('native_ok', process.arch)"; \
    }; \
    if [ -d node_modules/better-sqlite3 ] && [ -f "$stamp" ]; then \
      got=$(sha256sum package-lock.json | awk '{print $1}'); \
      want=$(cat "$stamp"); \
      if [ "$got" = "$want" ]; then \
        echo "native deps prebaked $got"; \
      else \
        echo "lockfile != native deps, rebuild"; \
        rebuild; \
      fi; \
    else \
      rebuild; \
    fi

FROM ${NODE_RUNTIME_IMAGE}
WORKDIR /app
ARG GIT_SHA=
LABEL org.moyoung.git-sha=${GIT_SHA}
COPY --from=build /app /app
COPY --from=native /app/node_modules /app/node_modules
ENV NODE_ENV=production \
    PORT=3000 \
    DATABASE_URL=file:/data/moy-requestly/dev.db
EXPOSE 3000
CMD ["npm", "run", "start"]
