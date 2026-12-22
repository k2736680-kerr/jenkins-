#!/bin/bash
# 构建并推送 Flutter Android CI 基础镜像（linux/amd64）。在任意一台 build worker 上执行。
# 只加新标签，不覆盖旧标签（升级时请递增 REV，如 r1 -> r2，或调整 FLUTTER_VER）。
#
# 用法：
#   DRY_RUN=1 bash build-base.sh                                  # 仅打印命令
#   bash build-base.sh                                            # 仅本地构建验证，不推送
#   PUSH=1 REGISTRY_USER=... REGISTRY_PASSWORD=... bash build-base.sh   # 构建并推送到火山仓
#
# 可选环境变量：
#   REG=moyoung-cn-guangzhou.cr.volces.com/service
#   FLUTTER_VER=3.41.8
#   REV=r1
#   BASE_IMAGE=docker.m.daocloud.io/library/ubuntu:24.04
#   FORCE=1   # 忽略远端已存在检查并强制构建（仅在确需验证时使用）
set -euo pipefail

REG="${REG:-moyoung-cn-guangzhou.cr.volces.com/service}"
FLUTTER_VER="${FLUTTER_VER:-3.41.8}"
REV="${REV:-r1}"
BASE_IMAGE="${BASE_IMAGE:-docker.m.daocloud.io/library/ubuntu:24.04}"
DRY_RUN="${DRY_RUN:-0}"
PUSH="${PUSH:-0}"
FORCE="${FORCE:-0}"

HERE="$(cd "$(dirname "$0")" && pwd)"
case "$HERE" in
  /tmp/*)
    echo "ERROR: 请不要在 /tmp 下执行（worker 上容器挂载要求使用工作区路径）" >&2
    exit 1
    ;;
esac

TAG="${REG}/flutter-ci:${FLUTTER_VER}-jdk17-${REV}-amd64"
HOST="${REG%%/*}"

if [ "$DRY_RUN" = "1" ]; then
  echo "[DRY_RUN] target=${TAG}"
  echo "[DRY_RUN] docker pull --platform linux/amd64 ${BASE_IMAGE}"
  echo "[DRY_RUN] DOCKER_BUILDKIT=1 BUILDX_NO_DEFAULT_ATTESTATIONS=1 docker build --network=host --platform linux/amd64 --build-arg BASE_IMAGE=${BASE_IMAGE} --build-arg FLUTTER_VERSION=${FLUTTER_VER} -f ${HERE}/Dockerfile -t ${TAG} ${HERE}"
  if [ "$PUSH" = "1" ]; then
    echo "[DRY_RUN] docker login ${HOST} && docker push ${TAG}"
  fi
  exit 0
fi

export DOCKER_BUILDKIT=1
export BUILDX_NO_DEFAULT_ATTESTATIONS=1

DOCKER_CFG="$(mktemp -d)"
cleanup() {
  DOCKER_CONFIG="$DOCKER_CFG" docker logout "$HOST" >/dev/null 2>&1 || true
  rm -rf "$DOCKER_CFG"
}
trap cleanup EXIT

if [ -n "${REGISTRY_PASSWORD:-}" ]; then
  printf '%s' "$REGISTRY_PASSWORD" | DOCKER_CONFIG="$DOCKER_CFG" docker login "$HOST" --username "${REGISTRY_USER:?REGISTRY_USER required}" --password-stdin >/dev/null
fi

if [ "$FORCE" != "1" ] && [ "$PUSH" = "1" ]; then
  if DOCKER_CONFIG="$DOCKER_CFG" docker manifest inspect "$TAG" >/dev/null 2>&1; then
    echo "skip (镜像已存在): $TAG"
    exit 0
  fi
fi

docker pull --platform linux/amd64 "$BASE_IMAGE"
docker build \
  --network=host \
  --platform linux/amd64 \
  --build-arg "BASE_IMAGE=${BASE_IMAGE}" \
  --build-arg "FLUTTER_VERSION=${FLUTTER_VER}" \
  -f "$HERE/Dockerfile" \
  -t "$TAG" \
  "$HERE"

got_arch="$(docker image inspect "$TAG" --format '{{.Architecture}}')"
if [ "$got_arch" != "amd64" ]; then
  echo "ERROR: $TAG Architecture=${got_arch}, expected amd64" >&2
  exit 1
fi

if [ "$PUSH" = "1" ]; then
  DOCKER_CONFIG="$DOCKER_CFG" docker push "$TAG"
  echo "pushed $TAG"
else
  echo "built locally (未推送，如需推送请加 PUSH=1): $TAG"
fi
