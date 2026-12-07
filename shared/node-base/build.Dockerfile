# node-build:26-bookworm-r1-{amd64,arm64}
# 编译层。业务镜像和 CI 共用：python3/make/g++ 已装好，不再每次 apt。
# 不含业务 node_modules（那是 <项目>-deps）。
# 由 build-base.sh 传入已经按架构拉好的本地标签，不要在这里直接 FROM docker.io。
ARG NODE_BASE=node:26-bookworm
FROM ${NODE_BASE}

RUN set -eux; \
    if [ -f /etc/apt/sources.list.d/debian.sources ]; then \
      sed -i 's/deb.debian.org/mirrors.aliyun.com/g; s/security.debian.org/mirrors.aliyun.com/g' /etc/apt/sources.list.d/debian.sources; \
    fi; \
    if [ -f /etc/apt/sources.list ]; then \
      sed -i 's/deb.debian.org/mirrors.aliyun.com/g; s/security.debian.org/mirrors.aliyun.com/g' /etc/apt/sources.list; \
    fi; \
    apt-get update; \
    apt-get install -y --no-install-recommends python3 make g++; \
    rm -rf /var/lib/apt/lists/*; \
    g++ --version; \
    python3 --version

# 官方 node 的全局 npmrc 在 /usr/local/etc/npmrc。业务仓 .npmrc 仍可覆盖。
RUN printf '%s\n' 'registry=https://registry.npmmirror.com' > /usr/local/etc/npmrc \
    && npm config get registry | grep -q npmmirror
