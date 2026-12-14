#!/bin/bash
# 构建并推送 Node 基础镜像：node-build、node-runtime，各 amd64 / arm64。
# 在一台 build worker 上执行。只加新标签，不覆盖旧标签。
# 默认只打印命令，不拉取、不构建、不推送。
#
#   bash build-base.sh
#   PUSH=1 REGISTRY_USER=... REGISTRY_PASSWORD=... bash build-base.sh
#
# 可选：REG=...  REV=r1  NODE_VER=26-bookworm
#       NODE_BOOKWORM_IMG=...  NODE_SLIM_IMG=...
#
# arm64 必须 docker pull --platform linux/arm64 后打本地唯一标签，再
# DOCKER_BUILDKIT=1 docker build --platform。禁止用经典构建把宿主机 amd64
# 标成 arm64。不要用 docker-container 驱动的 buildx（会拉 moby/buildkit）。
# 说明：shared/docs/方案-Next基础镜像.md
set -euo pipefail

REG="${REG:-moyoung-cn-guangzhou.cr.volces.com/service}"
REV="${REV:-r1}"
NODE_VER="${NODE_VER:-26-bookworm}"
NODE_BOOKWORM_IMG="${NODE_BOOKWORM_IMG:-docker.m.daocloud.io/library/node:${NODE_VER}}"
NODE_SLIM_IMG="${NODE_SLIM_IMG:-docker.m.daocloud.io/library/node:${NODE_VER}-slim}"
HERE="$(cd "$(dirname "$0")" && pwd)"
PUSH="${PUSH:-0}"

if [ "$PUSH" = "1" ]; then
  case "$HERE" in
    /tmp/*) echo "ERROR: 请把脚本放在 worker 工作区里执行，不要放 /tmp" >&2; exit 1 ;;
  esac
fi

build_one() {
  local arch="$1" base_img="$2" dockerfile="$3" tag="$4"
  local local_base="node-base-local:${NODE_VER}-${arch}-$(basename "$dockerfile" .Dockerfile)"
  echo "docker pull --platform linux/${arch} ${base_img}"
  echo "docker tag ${base_img} ${local_base}"
  echo "docker build --network=host --platform linux/${arch} --build-arg NODE_BASE=${local_base} -f ${dockerfile} -t ${tag} ${HERE}"
  echo "docker image inspect ${tag} --format '{{.Architecture}}'  # 必须是 ${arch}"
  echo "docker push ${tag}"
}

echo "# REG=${REG} REV=${REV} NODE_VER=${NODE_VER} PUSH=${PUSH}"
for arch in amd64 arm64; do
  build_one "$arch" "$NODE_BOOKWORM_IMG" "$HERE/build.Dockerfile" \
    "${REG}/node-build:${NODE_VER}-${REV}-${arch}"
  build_one "$arch" "$NODE_SLIM_IMG" "$HERE/runtime.Dockerfile" \
    "${REG}/node-runtime:${NODE_VER}-slim-${REV}-${arch}"
done

if [ "$PUSH" != "1" ]; then
  echo "# 未推送。确认后：PUSH=1 REGISTRY_USER=... REGISTRY_PASSWORD=... bash $0"
  exit 0
fi

export DOCKER_BUILDKIT=1
export BUILDX_NO_DEFAULT_ATTESTATIONS=1
HOST="${REG%%/*}"
printf '%s' "$REGISTRY_PASSWORD" | docker login "$HOST" --username "${REGISTRY_USER:?REGISTRY_USER required}" --password-stdin >/dev/null
exists() { docker manifest inspect "$1" >/dev/null 2>&1; }

run_build() {
  local arch="$1" base_img="$2" dockerfile="$3" tag="$4"
  if exists "$tag"; then
    echo "skip (已存在): $tag"
    return 0
  fi
  local local_base="node-base-local:${NODE_VER}-${arch}-$(basename "$dockerfile" .Dockerfile)"
  docker pull --platform "linux/${arch}" "$base_img"
  docker tag "$base_img" "$local_base"
  echo "base local tag=${local_base} inspect_arch=$(docker image inspect "$local_base" --format '{{.Architecture}}') want=${arch}"
  docker build --network=host --platform "linux/${arch}" --build-arg "NODE_BASE=${local_base}" \
    -f "$dockerfile" -t "$tag" "$HERE"
  local got
  got="$(docker image inspect "$tag" --format '{{.Architecture}}')"
  if [ "$got" != "$arch" ]; then
    echo "ERROR: $tag Architecture=$got, expected $arch" >&2
    exit 1
  fi
  docker push "$tag"
  echo "pushed $tag"
}

for arch in amd64 arm64; do
  run_build "$arch" "$NODE_BOOKWORM_IMG" "$HERE/build.Dockerfile" \
    "${REG}/node-build:${NODE_VER}-${REV}-${arch}"
  run_build "$arch" "$NODE_SLIM_IMG" "$HERE/runtime.Dockerfile" \
    "${REG}/node-runtime:${NODE_VER}-slim-${REV}-${arch}"
done
echo "NODE_BASE_OK rev=${REV}"
