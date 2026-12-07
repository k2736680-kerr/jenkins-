# node-runtime:26-bookworm-slim-r1-{amd64,arm64}
# 运行层。只有 node slim，不装编译器，不写 NODE_ENV / PORT / DATABASE_URL（那些是业务镜像的事）。
ARG NODE_BASE=node:26-bookworm-slim
FROM ${NODE_BASE}

RUN node --version && npm --version
