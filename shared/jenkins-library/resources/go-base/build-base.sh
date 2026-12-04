#!/bin/bash
# 构建并推送 Go 基础镜像（编译层 + 运行层两个架构）。在一台 build worker 上执行。
# 只加新标签，不覆盖旧标签。改版本：改 REV / ALPINE_VER / GO_VER，再改 resources/go/base-images.json。
#
# 用法：
#   REGISTRY_USER=... REGISTRY_PASSWORD=... bash build-base.sh
#   可选：REG=...  REV=r4  ALPINE_VER=3.20  GO_VER=1.26  ALPINE_IMG=...  GOLANG_IMG=...
#
# arm64 必须 docker pull --platform linux/arm64 后打本地唯一标签，再用
# DOCKER_BUILDKIT=1 docker build --platform。禁止用经典构建把宿主机 amd64 alpine 标成 arm64。
# worker 出不了 Docker Hub，不要用 docker-container 驱动的 buildx（会拉 moby/buildkit）。
set -euo pipefail

REG="${REG:-moyoung-cn-guangzhou.cr.volces.com/service}"
REV="${REV:-r4}"
ALPINE_VER="${ALPINE_VER:-3.20}"
GO_VER="${GO_VER:-1.26}"
ALPINE_IMG="${ALPINE_IMG:-docker.m.daocloud.io/library/alpine:${ALPINE_VER}}"
GOLANG_IMG="${GOLANG_IMG:-docker.m.daocloud.io/library/golang:${GO_VER}}"
HERE="$(cd "$(dirname "$0")" && pwd)"
case "$HERE" in
  /tmp/*) echo "ERROR: 请把脚本放在 worker 工作区里执行（docker run -v 的路径是宿主机路径，/tmp 不共享）" >&2; exit 1 ;;
esac
export DOCKER_BUILDKIT=1
export BUILDX_NO_DEFAULT_ATTESTATIONS=1

HOST="${REG%%/*}"
if [ -n "${REGISTRY_PASSWORD:-}" ]; then
  printf '%s' "$REGISTRY_PASSWORD" | docker login "$HOST" --username "${REGISTRY_USER:?REGISTRY_USER required}" --password-stdin >/dev/null
fi
exists() { docker manifest inspect "$1" >/dev/null 2>&1; }

DATA="$(mktemp -d "$HERE/data.XXXXXX")"
trap 'rm -rf "$DATA" "$HERE/data"' EXIT
docker pull --platform linux/amd64 "$ALPINE_IMG"
docker run --rm --platform linux/amd64 \
  -e HOST_UID="$(id -u)" -e HOST_GID="$(id -g)" \
  -v "$DATA:/out" "$ALPINE_IMG" sh -c '
  set -e
  apk add --no-cache ca-certificates tzdata >/dev/null
  mkdir -p /out/etc/ssl/certs /out/usr/share
  cp /etc/ssl/certs/ca-certificates.crt /out/etc/ssl/certs/
  cp -r /usr/share/zoneinfo /out/usr/share/
  chmod -R a+rX /out
  chown -R "$HOST_UID:$HOST_GID" /out'
rm -rf "$HERE/data"
mv "$DATA" "$HERE/data"
DATA=""

for ARCH in amd64 arm64; do
  TAG="${REG}/go-runtime:alpine${ALPINE_VER}-${REV}-${ARCH}"
  if exists "$TAG"; then echo "skip (已存在): $TAG"; continue; fi
  LOCAL_BASE="go-alpine-base:${ALPINE_VER}-${ARCH}"
  docker pull --platform "linux/${ARCH}" "$ALPINE_IMG"
  docker tag "$ALPINE_IMG" "$LOCAL_BASE"
  echo "base local tag=$LOCAL_BASE inspect_arch=$(docker image inspect "$LOCAL_BASE" --format '{{.Architecture}}') want=$ARCH"
  docker build --network=host --platform "linux/${ARCH}" --build-arg "ALPINE=${LOCAL_BASE}" \
    -f "$HERE/runtime.Dockerfile" -t "$TAG" "$HERE"
  got="$(docker image inspect "$TAG" --format '{{.Architecture}}')"
  if [ "$got" != "$ARCH" ]; then
    echo "ERROR: $TAG Architecture=$got, expected $ARCH" >&2
    exit 1
  fi
  docker push "$TAG"
  echo "pushed $TAG"
done

TAG="${REG}/go-build:${GO_VER}-${REV}"
if exists "$TAG"; then
  echo "skip (已存在): $TAG"
else
  docker pull -q "$GOLANG_IMG" >/dev/null
  docker tag "$GOLANG_IMG" "$TAG"
  docker push "$TAG"
  echo "pushed $TAG"
fi
echo "BASE_OK rev=${REV}"
