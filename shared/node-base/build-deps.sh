#!/bin/bash
# 按业务仓 package-lock.json 构建 deps 镜像（build=amd64，native=amd64+arm64）。
# context 必须是业务仓根目录，且含 package.json、package-lock.json、.npmrc。
# 先有 node-build（build-base.sh）。默认只打印，不推送。
#
#   CONTEXT=/path/to/moy-requestly APP=moy-requestly bash build-deps.sh
#   PUSH=1 REGISTRY_USER=... REGISTRY_PASSWORD=... CONTEXT=... APP=moy-requestly bash build-deps.sh
#
# 可选：REG=...  DEPS_REV=r1  NODE_BUILD_REV=r1  NODE_VER=26-bookworm
#       NATIVE_PACKAGES="better-sqlite3 sharp @prisma/engines"
# 说明：shared/docs/方案-Next基础镜像.md
set -euo pipefail

REG="${REG:-moyoung-cn-guangzhou.cr.volces.com/service}"
APP="${APP:-moy-requestly}"
DEPS_REV="${DEPS_REV:-r1}"
NODE_VER="${NODE_VER:-26-bookworm}"
NODE_BUILD_REV="${NODE_BUILD_REV:-r1}"
CONTEXT="${CONTEXT:-.}"
NATIVE_PACKAGES="${NATIVE_PACKAGES:-better-sqlite3 sharp @prisma/engines}"
PUSH="${PUSH:-0}"
HERE="$(cd "$(dirname "$0")" && pwd)"
CONTEXT="$(cd "$CONTEXT" && pwd)"

for f in package.json package-lock.json .npmrc; do
  if [ ! -f "$CONTEXT/$f" ]; then
    echo "ERROR: $CONTEXT/$f 不存在" >&2
    exit 1
  fi
done

if command -v sha256sum >/dev/null 2>&1; then
  FULL=$(sha256sum "$CONTEXT/package-lock.json" | awk '{print $1}')
else
  FULL=$(shasum -a 256 "$CONTEXT/package-lock.json" | awk '{print $1}')
fi
SHORT=$(printf '%s' "$FULL" | cut -c1-12)
REPO="${REG}/${APP}-deps"

echo "# APP=${APP} LOCK12=${SHORT} LOCK_SHA=${FULL} DEPS_REV=${DEPS_REV} PUSH=${PUSH}"
echo "# build  ${REPO}:build-${SHORT}-${DEPS_REV}-amd64"
echo "# native ${REPO}:native-${SHORT}-${DEPS_REV}-amd64"
echo "# native ${REPO}:native-${SHORT}-${DEPS_REV}-arm64"

print_one() {
  local arch="$1" target="$2" tag="$3"
  local base="${REG}/node-build:${NODE_VER}-${NODE_BUILD_REV}-${arch}"
  local native_arg=""
  if [ "$target" = "deps-native" ]; then
    native_arg=" --build-arg NATIVE_PACKAGES='${NATIVE_PACKAGES}'"
  fi
  echo "docker pull --platform linux/${arch} ${base}"
  echo "docker build --network=host --platform linux/${arch} -f ${HERE}/deps.Dockerfile --target ${target} \\"
  echo "  --build-arg NODE_BUILD_IMAGE=${base} --build-arg LOCK_SHA=${FULL}${native_arg} \\"
  echo "  -t ${tag} ${CONTEXT}"
  echo "docker push ${tag}"
}

print_one amd64 deps-build "${REPO}:build-${SHORT}-${DEPS_REV}-amd64"
print_one amd64 deps-native "${REPO}:native-${SHORT}-${DEPS_REV}-amd64"
print_one arm64 deps-native "${REPO}:native-${SHORT}-${DEPS_REV}-arm64"

if [ "$PUSH" != "1" ]; then
  echo "# 未推送。node-build 必须先在仓库里。确认后加 PUSH=1。"
  exit 0
fi

export DOCKER_BUILDKIT=1
export BUILDX_NO_DEFAULT_ATTESTATIONS=1
HOST="${REG%%/*}"
printf '%s' "$REGISTRY_PASSWORD" | docker login "$HOST" --username "${REGISTRY_USER:?REGISTRY_USER required}" --password-stdin >/dev/null
exists() { docker manifest inspect "$1" >/dev/null 2>&1; }

run_one() {
  local arch="$1" target="$2" tag="$3"
  if exists "$tag"; then
    echo "skip (已存在): $tag"
    return 0
  fi
  local base="${REG}/node-build:${NODE_VER}-${NODE_BUILD_REV}-${arch}"
  docker pull --platform "linux/${arch}" "$base"
  local extra=()
  if [ "$target" = "deps-native" ]; then
    extra+=(--build-arg "NATIVE_PACKAGES=${NATIVE_PACKAGES}")
  fi
  docker build --network=host --platform "linux/${arch}" \
    -f "$HERE/deps.Dockerfile" --target "$target" \
    --build-arg "NODE_BUILD_IMAGE=${base}" \
    --build-arg "LOCK_SHA=${FULL}" \
    "${extra[@]}" \
    -t "$tag" "$CONTEXT"
  local got
  got="$(docker image inspect "$tag" --format '{{.Architecture}}')"
  if [ "$got" != "$arch" ]; then
    echo "ERROR: $tag Architecture=$got, expected $arch" >&2
    exit 1
  fi
  docker push "$tag"
  echo "pushed $tag"
}

run_one amd64 deps-build "${REPO}:build-${SHORT}-${DEPS_REV}-amd64"
run_one amd64 deps-native "${REPO}:native-${SHORT}-${DEPS_REV}-amd64"
run_one arm64 deps-native "${REPO}:native-${SHORT}-${DEPS_REV}-arm64"
echo "NODE_DEPS_OK app=${APP} lock12=${SHORT} rev=${DEPS_REV}"
