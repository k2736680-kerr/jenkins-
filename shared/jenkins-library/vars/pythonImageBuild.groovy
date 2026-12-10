// 在 build worker 上打 Python 镜像并推仓库。当前目录必须是检出的这次提交。
// 标签：<repo>:<git-sha7>-<arch>。同一 commit + 同一 Dockerfile → 标签确定，仓库里已有就跳过。
//
// 用业务仓 docker/Dockerfile（多阶段，官方 uv + ARG PYTHON_IMAGE），context 默认 '.'，buildx --pull。
// 构建前若存在 docker/.dockerignore，拷到上下文根 .dockerignore（Docker 只读 context 根 ignore）。
// FORCE_BUILD=true 时强制重打。

def call(Map img) {
    def sha = (env.GIT_SHA ?: '').toString().trim()
    if (!sha) {
        error('GIT_SHA 为空，无法给镜像打 tag')
    }
    def shortSha = sha.length() > 7 ? sha.substring(0, 7) : sha
    def test = img.envs.test
    def prod = img.envs.prod
    def mode = (img.buildPlatforms ?: 'auto').toString()

    def testImage = "${test.imageRepo}:${shortSha}-${test.arch}".toString()
    def prodImage = "${prod.imageRepo}:${shortSha}-${prod.arch}".toString()

    def sameRepo = test.imageRepo == prod.imageRepo
    if (imageExists(test, testImage)) {
        echo "skip build（已存在）: ${testImage}"
    } else {
        buildOne(test, testImage)
    }

    // 测试轨道只打测试架构；正式架构留给正式分支（审批前）再打。
    def buildProdArch = (env.CD_TRACK == 'prod' || env.BUILD_ONLY == 'true' || mode == 'both')
    if (test.arch != prod.arch) {
        if (sameRepo) {
            if (!buildProdArch) {
                echo "skip build（测试轨道暂不打正式架构 ${prod.arch}）: ${prodImage}"
            } else if (imageExists(prod, prodImage)) {
                echo "skip build（已存在）: ${prodImage}"
            } else {
                buildOne(prod, prodImage)
            }
        } else {
            error("测试与正式仓库不同（${test.imageRepo} / ${prod.imageRepo}），暂不支持")
        }
    } else if (!sameRepo) {
        if (buildProdArch) {
            retagPush(prod, testImage, prodImage)
        } else {
            echo "skip retag（测试轨道）: ${prodImage}"
        }
    } else {
        prodImage = testImage
    }

    if (mode == 'both' && test.arch == prod.arch) {
        def other = test.arch == 'amd64' ? 'arm64' : 'amd64'
        def otherImage = "${test.imageRepo}:${shortSha}-${other}".toString()
        if (imageExists(test, otherImage)) {
            echo "skip build（已存在）: ${otherImage}"
        } else {
            def e = new LinkedHashMap(test)
            e.arch = other
            e.platform = "linux/${other}".toString()
            buildOne(e, otherImage)
        }
    }

    env.CD_TEST_IMAGE = testImage
    env.CD_IMAGE = testImage
    env.CD_PROD_IMAGE = prodImage
    if (img.envs.backup) {
        if (img.envs.backup.arch != prod.arch) {
            error("备用环境架构 ${img.envs.backup.arch} 与正式 ${prod.arch} 不一致，备用服复用正式镜像，必须同架构")
        }
        env.CD_BACKUP_IMAGE = prodImage
    }
    echo "镜像 test=${env.CD_TEST_IMAGE} prod=${env.CD_PROD_IMAGE}"
}

/** 仓库里是否已有这个镜像标签（私有仓先登录）。FORCE_BUILD=true 时当作不存在。 */
def imageExists(Map e, String image) {
    if (env.CD_FORCE_BUILD == 'true') {
        echo "FORCE_BUILD=true，忽略仓库里已有的 ${image}"
        return false
    }
    def exists = false
    withCredentials([usernamePassword(credentialsId: e.registryCredential, usernameVariable: 'REGISTRY_USER', passwordVariable: 'REGISTRY_PASSWORD')]) {
        withEnv(["REG_HOST=${e.registryHost}", "IMG=${image}"]) {
            def rc = sh(returnStatus: true, script: '''
                set +x
                export DOCKER_CONFIG="$(mktemp -d)"
                trap 'rm -rf "$DOCKER_CONFIG"' EXIT
                printf '%s' "$REGISTRY_PASSWORD" | docker login "$REG_HOST" --username "$REGISTRY_USER" --password-stdin >/dev/null 2>&1 || true
                docker manifest inspect "$IMG" >/dev/null 2>&1
            ''')
            exists = (rc == 0)
        }
    }
    return exists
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
                trap 'docker logout "$REGISTRY_HOST" >/dev/null 2>&1 || true; rm -rf "$DOCKER_CONFIG"' EXIT
                printf '%s' "$REGISTRY_PASSWORD" | docker login "$REGISTRY_HOST" --username "$REGISTRY_USER" --password-stdin >/dev/null
                docker tag "$FROM_IMAGE" "$TO_IMAGE"
                docker push "$TO_IMAGE"
            '''
        }
    }
}
