// 在 build worker 上打 Python 镜像并推仓库。当前目录必须是检出的这次提交。
// 标签：<repo>:<git-sha7>-<arch>。同一 commit + 同一 Dockerfile → 标签确定，仓库里已有就跳过。
//
// 用业务仓 docker/Dockerfile（多阶段，官方 uv + ARG PYTHON_IMAGE），context 默认 '.'，buildx --pull。
// 构建前若存在 docker/.dockerignore，拷到上下文根 .dockerignore（Docker 只读 context 根 ignore）。
// FORCE_BUILD=true 时强制重打。

def call(Map img, Map plan = null) {
    if (plan == null) {
        plan = cdImageCheck.plan(img)
    }
    def test = img.envs.test
    def prod = img.envs.prod
    def buildProdArch = plan.buildProdArch
    def testImage = plan.testImage
    def prodImage = plan.prodImage
    def sameRepo = plan.sameRepo

    if (plan.allExist) {
        echo "skip build（本次轨道所需镜像已全部存在）: test=${testImage}" + (buildProdArch && prodImage != testImage ? " prod=${prodImage}" : '')
        cdImageCheck.applyEnv(img, plan)
        return
    }

    if (plan.testExists) {
        echo "skip build（已存在）: ${testImage}"
    } else {
        buildOne(test, testImage)
    }

    // 测试轨道只打测试架构；正式架构留给正式分支（审批前）再打。
    if (test.arch != prod.arch) {
        if (sameRepo) {
            if (!buildProdArch) {
                echo "skip build（测试轨道暂不打正式架构 ${prod.arch}）: ${prodImage}"
            } else if (plan.prodExists) {
                echo "skip build（已存在）: ${prodImage}"
            } else {
                buildOne(prod, prodImage)
            }
        } else {
            error("测试与正式仓库不同（${test.imageRepo} / ${prod.imageRepo}），暂不支持")
        }
    } else if (!sameRepo) {
        if (!buildProdArch) {
            echo "skip retag（测试轨道）: ${prodImage}"
        } else if (plan.prodExists) {
            echo "skip retag（已存在）: ${prodImage}"
        } else {
            retagPush(prod, testImage, prodImage)
        }
    }

    if (plan.needOther) {
        def other = plan.otherArch
        def otherImage = plan.otherImage
        if (plan.otherExists) {
            echo "skip build（已存在）: ${otherImage}"
        } else {
            def e = new LinkedHashMap(test)
            e.arch = other
            e.platform = "linux/${other}".toString()
            buildOne(e, otherImage)
        }
    }

    cdImageCheck.applyEnv(img, plan)
}

/** 仓库里是否已有这个镜像标签（委托 cdImageCheck，明确 404 才返回 false）。 */
def imageExists(Map e, String image) {
    return cdImageCheck.exists(e, image)
}

def buildOne(Map e, String image) {
    def b = e.build
    if (!b.dockerfile || !fileExists(b.dockerfile)) {
        error("找不到业务仓 Dockerfile：${b.dockerfile ?: 'docker/Dockerfile'}")
    }
    def extraArgs = []
    def shortSha = (env.GIT_SHA ?: '').toString().trim()
    if (shortSha.length() > 7) { shortSha = shortSha.substring(0, 7) }
    if (shortSha) {
        extraArgs << "--build-arg=GIT_SHA=${shortSha}".toString()
    }
    if (b.buildArgs instanceof Map) {
        b.buildArgs.each { k, v ->
            if (k && v != null && v.toString().trim()) {
                extraArgs << "--build-arg=${k}=${v}".toString()
            }
        }
    }
    withCredentials([usernamePassword(credentialsId: e.registryCredential, usernameVariable: 'REGISTRY_USER', passwordVariable: 'REGISTRY_PASSWORD')]) {
        withEnv([
            "IMAGE=${image}", "PLATFORM=${e.platform}", "DOCKERFILE=${b.dockerfile}",
            "CONTEXT=${b.context ?: '.'}", "REGISTRY_HOST=${e.registryHost}",
            "EXTRA_BUILD_ARGS=${extraArgs.join(' ')}",
        ]) {
            sh '''
                set -eo pipefail
                EXTRA_BUILD_ARGS="${EXTRA_BUILD_ARGS:-}"
                # docker/.dockerignore 权威；Docker 只读 context 根 .dockerignore
                if [ -f docker/.dockerignore ]; then
                  cp -f docker/.dockerignore .dockerignore
                fi
                export DOCKER_CONFIG="$(mktemp -d)"
                BUILDX_BIN=""
                for c in \
                  /usr/local/lib/docker/cli-plugins/docker-buildx \
                  /usr/libexec/docker/cli-plugins/docker-buildx \
                  /home/jenkins/.docker/cli-plugins/docker-buildx \
                  "$(command -v docker-buildx 2>/dev/null || true)"; do
                  if [ -n "$c" ] && [ -x "$c" ]; then BUILDX_BIN=$c; break; fi
                done
                if [ -z "${BUILDX_BIN:-}" ]; then
                  echo "ERROR: docker-buildx not found (need multi-arch BuildKit)" >&2
                  exit 1
                fi
                mkdir -p "$DOCKER_CONFIG/cli-plugins"
                ln -sfn "$BUILDX_BIN" "$DOCKER_CONFIG/cli-plugins/docker-buildx"
                retry_cmd() {
                  label=$1; max=$2; base=$3; shift 3
                  [ "${1-}" = "--" ] && shift
                  n=1
                  while :; do
                    if "$@"; then return 0; fi
                    if [ "$n" -ge "$max" ]; then
                      echo "ERROR: ${label} failed after ${max} attempts" >&2
                      return 1
                    fi
                    sleep_sec=$((base * n))
                    echo "WARN: ${label} failed (attempt ${n}/${max}), sleep ${sleep_sec}s" >&2
                    sleep "$sleep_sec"
                    n=$((n + 1))
                  done
                }
                docker_login_one() {
                  printf '%s' "$REGISTRY_PASSWORD" | docker login "$1" --username "$REGISTRY_USER" --password-stdin >/dev/null
                }
                trap 'docker logout "$REGISTRY_HOST" >/dev/null 2>&1 || true; rm -rf "$DOCKER_CONFIG"' EXIT
                retry_cmd "docker login $REGISTRY_HOST" 5 5 -- docker_login_one "$REGISTRY_HOST"
                echo "buildx build ${IMAGE} platform=${PLATFORM} -f ${DOCKERFILE} context=${CONTEXT} ${EXTRA_BUILD_ARGS}"
                # shellcheck disable=SC2086
                set -- $EXTRA_BUILD_ARGS
                retry_cmd "buildx build ${IMAGE}" 2 5 -- \
                  "$BUILDX_BIN" build --load --pull --network=host --platform "$PLATFORM" \
                    -f "$DOCKERFILE" "$@" -t "$IMAGE" "$CONTEXT"
                echo "docker push ${IMAGE}"
                retry_cmd "docker push ${IMAGE}" 5 5 -- docker push "$IMAGE"
            '''
        }
    }
}

def retagPush(Map e, String from, String to) {
    withCredentials([usernamePassword(credentialsId: e.registryCredential, usernameVariable: 'REGISTRY_USER', passwordVariable: 'REGISTRY_PASSWORD')]) {
        withEnv(["FROM_IMAGE=${from}", "TO_IMAGE=${to}", "REGISTRY_HOST=${e.registryHost}"]) {
            sh '''
                set -euo pipefail
                export DOCKER_CONFIG="$(mktemp -d)"
                trap 'docker logout "$REGISTRY_HOST" >/dev/null 2>&1 || true; if [ -n "${FROM_HOST:-}" ] && [ "$FROM_HOST" != "$REGISTRY_HOST" ]; then docker logout "$FROM_HOST" >/dev/null 2>&1 || true; fi; rm -rf "$DOCKER_CONFIG"' EXIT
                FROM_HOST="${FROM_IMAGE%%/*}"
                if [ "$FROM_HOST" != "$REGISTRY_HOST" ]; then
                  printf '%s' "$REGISTRY_PASSWORD" | docker login "$FROM_HOST" --username "$REGISTRY_USER" --password-stdin >/dev/null
                fi
                printf '%s' "$REGISTRY_PASSWORD" | docker login "$REGISTRY_HOST" --username "$REGISTRY_USER" --password-stdin >/dev/null
                if ! docker image inspect "$FROM_IMAGE" >/dev/null 2>&1; then
                  echo "local missing ${FROM_IMAGE}, pulling before retag"
                  docker pull "$FROM_IMAGE"
                fi
                docker tag "$FROM_IMAGE" "$TO_IMAGE"
                docker push "$TO_IMAGE"
            '''
        }
    }
}
