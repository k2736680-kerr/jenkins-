# Go 运行层基础镜像。目标架构的 alpine 上不执行任何命令：
# 证书和时区数据由 build-base.sh 先在本机架构的 alpine 里装好，复制到 data/，这里只 COPY。
ARG ALPINE=alpine:3.20
FROM ${ALPINE}
COPY data/ /
ENV TZ=Asia/Shanghai
