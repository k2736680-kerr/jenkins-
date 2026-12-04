# 参考模板：拷进业务仓根目录 Dockerfile（跟代码走）。流水线默认不再代写。
# 程序已在 worker 上由 goImageBuild 用编译层镜像编好，放在构建上下文的 app/ 里，
# 这里只做复制，不在镜像里执行任何命令（所以 x86 worker 上不需要 qemu 就能打 arm64 镜像）。
#   RUNTIME_IMAGE  运行层基础镜像（共用 go-runtime，已含证书和时区）
#   REVISION       提交号
ARG RUNTIME_IMAGE
FROM ${RUNTIME_IMAGE}
ARG REVISION=unknown
LABEL org.opencontainers.image.revision=${REVISION}
WORKDIR /app
COPY app/ /app/
ENTRYPOINT ["/app/entrypoint"]
