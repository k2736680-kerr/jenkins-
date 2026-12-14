// 在 build worker 上打镜像并推仓库。当前目录必须是检出的这次提交（锁定 SHA）。
//
// 标签：<仓库>:<git-sha7>-<arch>。同一次构建里、部署之前打完并推上去。
//   buildPlatforms=auto：两个环境架构不同就打两张，相同只打一张。
//   buildPlatforms=both：amd64 和 arm64 都打。
// 架构相同但仓库不同：打一张，再推到另一个仓库。
// 两张架构不同时，对比 Go 版本和依赖模块，不一致则失败，不部署。
//
// 打包方式：先在编译层镜像里交叉编译，再把程序复制进目标架构的运行层。
// 镜像构建不执行命令。审批之后的部署只 pull，不再编译。

def call(Map img) {
    def sha = (env.GIT_SHA ?: '').toString().trim()
    def full = (env.GIT_FULL ?: '').toString().trim()
    if (!sha) {
        error('GIT_SHA 为空，无法给镜像打 tag')
    }
    def shortSha = sha.length() > 7 ? sha.substring(0, 7) : sha
    def test = img.envs.test
    def prod = img.envs.prod
    def mode = (img.buildPlatforms ?: 'auto').toString()
    // build.revisionShort=true：REVISION 传 7 位（业务仓用 REVISION 写版本号且不能改仓时）；默认 false 仍是 40 位。
    def revisionShort = (test?.build?.revisionShort == true || test?.build?.revisionShort?.toString() == 'true')
    def revision = revisionShort ? shortSha : (full ?: sha)
    if (revisionShort) {
        echo "build.revisionShort=true，REVISION=${revision}"
    }

    def testImage = "${test.imageRepo}:${shortSha}-${test.arch}".toString()
    def prodImage = "${prod.imageRepo}:${shortSha}-${prod.arch}".toString()

    // 同一个 commit + 同一个 Dockerfile 产出的标签是确定的：仓库里已有就跳过构建。
    // 同仓但异构时标签不同（-amd64 / -arm64），必须分别检查，不能用 sameRepo 把 testExists 当成 prodExists。
    def sameRepo = test.imageRepo == prod.imageRepo
    def testExists = imageExists(test, testImage)
    def prodExists = (sameRepo && test.arch == prod.arch) ? testExists : imageExists(prod, prodImage)

    if (testExists) {
        echo "skip build（已存在）: ${testImage}"
    } else {
        buildOne(test, testImage, revision)
    }

    if (test.arch != prod.arch) {
        if (prodExists) {
            echo "skip build（已存在）: ${prodImage}"
        } else {
            buildOne(prod, prodImage, revision)
        }
        if (!testExists && !prodExists) {
            compareImages(img, testImage, prodImage)
        } else {
            echo 'skip compare：至少一张镜像已在仓库存在，沿用上次构建时的对比结果'
        }
    } else if (!sameRepo) {
        if (prodExists) {
            echo "skip retag（已存在）: ${prodImage}"
        } else {
            retagPush(prod, testImage, prodImage)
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
            buildOne(envForArch(test, other), otherImage, revision)
            compareImages(img, testImage, otherImage, test.platform, "linux/${other}".toString())
        }
    }

    env.CD_TEST_IMAGE = testImage
    env.CD_IMAGE = testImage
    env.CD_PROD_IMAGE = prodImage

    def testExtraLines = []
    def prodExtraLines = []
    (test?.build?.extraImages ?: []).each { ex ->
        if (!ex?.placeholder || !ex?.dockerfile || !ex?.imageRepo) {
            error("build.extraImages 缺少 placeholder / dockerfile / imageRepo")
        }
        def exTestImg = "${ex.imageRepo}:${shortSha}-${test.arch}".toString()
        def exProdRepo = ex.prodImageRepo ?: ex.imageRepo
        def exProdImg = "${exProdRepo}:${shortSha}-${prod.arch}".toString()

        def exTestEnv = new LinkedHashMap(test)
        exTestEnv.imageRepo = ex.imageRepo
        exTestEnv.registryHost = ex.imageRepo.split('/')[0]
        exTestEnv.build = test.build + [dockerfile: ex.dockerfile, binaries: [], goImageFromDockerfile: true, context: ex.context ?: test.build.context]

        def exProdEnv = new LinkedHashMap(prod)
        exProdEnv.imageRepo = exProdRepo
        exProdEnv.registryHost = exProdRepo.split('/')[0]
        exProdEnv.build = prod.build + [dockerfile: ex.dockerfile, binaries: [], goImageFromDockerfile: true, context: ex.context ?: prod.build.context]

        def exSameRepo = ex.imageRepo == exProdRepo
        def exTestExists = imageExists(exTestEnv, exTestImg)
        def exProdExists = (exSameRepo && test.arch == prod.arch) ? exTestExists : imageExists(exProdEnv, exProdImg)

        if (exTestExists) {
            echo "skip build（已存在）: ${exTestImg}"
        } else {
            buildOne(exTestEnv, exTestImg, revision)
        }
        if (test.arch != prod.arch) {
            if (exProdExists) {
                echo "skip build（已存在）: ${exProdImg}"
            } else {
                buildOne(exProdEnv, exProdImg, revision)
            }
        } else if (!exSameRepo) {
            if (exProdExists) {
                echo "skip retag（已存在）: ${exProdImg}"
            } else {
                retagPush(exProdEnv, exTestImg, exProdImg)
            }
        } else {
            exProdImg = exTestImg
        }
        testExtraLines << "${ex.placeholder}|${exTestImg}"
        prodExtraLines << "${ex.placeholder}|${exProdImg}"
    }
    env.CD_TEST_EXTRA_IMAGES = testExtraLines.join('\n')
    env.CD_PROD_EXTRA_IMAGES = prodExtraLines.join('\n')

    if (img.envs.backup) {
        if (img.envs.backup.arch != prod.arch) {
            error("备用环境架构 " + img.envs.backup.arch + " 与正式 " + prod.arch + " 不一致，暂不支持自动构建")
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

/** 同一套编译参数，换成另一个架构的运行层。 */
def envForArch(Map e, String arch) {
    def copy = new LinkedHashMap(e)
    copy.arch = arch
    copy.platform = arch == 'arm64' ? 'linux/arm64' : 'linux/amd64'
    def runtime = (e.runtimeImage ?: '').toString()
    if (runtime.endsWith('-amd64') || runtime.endsWith('-arm64')) {
        copy.runtimeImage = runtime.substring(0, runtime.lastIndexOf('-')) + "-${arch}"
    }
    return copy
}

def buildOne(Map e, String image, String revision) {
    def b = e.build
    // 新约定：业务仓必须有 Dockerfile（build.dockerfile）。
    //   + binaries → worker 先 go build，再用仓内薄 Dockerfile COPY（vega-api）
    //   仅 dockerfile → 仓内多阶段/特殊依赖（martech）
    // 过渡：未写 dockerfile 且有 binaries 时，临时用共享库参考模板。
    if (!b.dockerfile && !b.binaries) {
        error('缺少 build.dockerfile（业务仓 Dockerfile 路径），或至少写 build.binaries')
    }
    prepareContext(b)
    def binaries = (b.binaries ?: []).collect { "${it.out}:${it.pkg}".toString() }.join(' ')
    // goImageFromDockerfile=true：无 binaries 时不传 GO_IMAGE，用 Dockerfile ARG 默认（开发维护 Go 版本）
    def goFromDockerfile = (b.goImageFromDockerfile == true) && !binaries
    def extraArgs = []
    b.buildArgs.each { k, v -> extraArgs << "--build-arg=${k}=${v}".toString() }
    writeFile file: '.go-image.args', text: extraArgs.join('\n') + (extraArgs ? '\n' : '')
    def dockerfile = b.dockerfile ? b.dockerfile : ''
    if (!dockerfile) {
        echo 'WARN: 未写 build.dockerfile，临时用共享库 resources/go/app.Dockerfile；新项目请把 Dockerfile 放进业务仓'
        writeFile file: '.go-image.Dockerfile', text: libraryResource('go/app.Dockerfile')
        dockerfile = '.go-image.Dockerfile'
    }
    if (b.loop == true) {
        writeFile file: '.go-image-loop.go', text: libraryResource('go/loop.go')
    }

    def loginHosts = [e.registryHost, e.runtimeImage.split('/')[0]]
    if (!goFromDockerfile) {
        loginHosts << e.goBuildImage.split('/')[0]
    }
    loginHosts = loginHosts.unique().join(' ')
    def precheck = goFromDockerfile ? e.runtimeImage : [e.goBuildImage, e.runtimeImage].unique().join(' ')
    // sha7 给二进制 / SERVICE_VERSION；REVISION 默认 40 位（LABEL）；revisionShort 时与 sha7 相同
    def gitSha7 = (env.GIT_SHA ?: '').toString().trim()
    if (gitSha7.length() > 7) { gitSha7 = gitSha7.substring(0, 7) }

    writeFile file: '.docker-push-repair.sh', text: libraryResource('scripts/docker-push-repair.sh')
    withCredentials([usernamePassword(credentialsId: e.registryCredential, usernameVariable: 'REGISTRY_USER', passwordVariable: 'REGISTRY_PASSWORD')]) {
        withEnv([
            "IMAGE=${image}",
            "PLATFORM=${e.platform}",
            "GOARCH=${e.arch}",
            "GO_IMAGE=${e.goBuildImage}",
            "RUNTIME_IMAGE=${e.runtimeImage}",
            "BINARIES=${binaries}",
            "GO_FROM_DOCKERFILE=${goFromDockerfile ? '1' : '0'}",
            "ENTRY=${b.entry}",
            "LOOP=${b.loop == true ? '1' : '0'}",
            "REVISION=${revision}",
            "GIT_SHA=${gitSha7}",
            "DOCKERFILE=${dockerfile}",
            "CONTEXT=${b.context}",
            "LOGIN_HOSTS=${loginHosts}",
            "PRECHECK_IMAGES=${precheck}",
        ]) {
            sh '''
                set -euo pipefail
                # Jenkins withEnv 会丢掉空字符串，这里给默认值，避免 set -u 炸
                BINARIES="${BINARIES-}"
                GO_FROM_DOCKERFILE="${GO_FROM_DOCKERFILE-0}"
                ENTRY="${ENTRY-}"
                LOOP="${LOOP-0}"
                export DOCKER_CONFIG="$(mktemp -d)"
                . ./.docker-push-repair.sh
                # jenkins-agent 跑在容器里：宿主机 /usr/libexec 不可见；优先容器内插件路径
                BUILDX_BIN=""
                for c in \
                  /usr/local/lib/docker/cli-plugins/docker-buildx \
                  /usr/libexec/docker/cli-plugins/docker-buildx \
                  /home/jenkins/.docker/cli-plugins/docker-buildx \
                  /home/hadoop/jenkins-agent/work/.ci-bin/docker-buildx \
                  "$(command -v docker-buildx 2>/dev/null || true)"; do
                  if [ -n "$c" ] && [ -x "$c" ]; then BUILDX_BIN=$c; break; fi
                done
                if [ -z "${BUILDX_BIN:-}" ]; then
                  echo "ERROR: docker-buildx not found (need multi-arch BuildKit). HOME=${HOME:-}" >&2
                  docker version >&2 || true
                  ls -la /usr/local/lib/docker/cli-plugins /usr/libexec/docker/cli-plugins /home/jenkins/.docker/cli-plugins 2>&1 || true
                  exit 1
                fi
                echo "using buildx=$BUILDX_BIN HOME=${HOME:-} $( "$BUILDX_BIN" version 2>/dev/null | head -1 )"
                mkdir -p "$DOCKER_CONFIG/cli-plugins"
                ln -sfn "$BUILDX_BIN" "$DOCKER_CONFIG/cli-plugins/docker-buildx"
                docker_build() {
                  # --load：结果进本地 docker，供随后 docker push
                  # 关掉默认 attestation：Volcengine CR 对 manifest list/attestation 偶发 blob not found
                  if [ "${CD_FORCE_BUILD-}" = "true" ]; then
                    "$BUILDX_BIN" build --load --network=host --provenance=false --sbom=false --no-cache "$@"
                  else
                    "$BUILDX_BIN" build --load --network=host --provenance=false --sbom=false "$@"
                  fi
                }
                # 网络瞬态（尤其 systemd-resolved 127.0.0.53 DNS 超时）时重试 login / push / manifest
                retry_cmd() {
                  # retry_cmd <label> <max> <sleep_base_sec> -- <command...>
                  label=$1; max=$2; backoff=$3; shift 3
                  [ "${1-}" = "--" ] && shift
                  n=1
                  while :; do
                    if "$@"; then
                      return 0
                    fi
                    if [ "$n" -ge "$max" ]; then
                      echo "ERROR: ${label} failed after ${max} attempts" >&2
                      return 1
                    fi
                    sleep_sec=$((backoff * n))
                    echo "WARN: ${label} failed (attempt ${n}/${max}), sleep ${sleep_sec}s then retry" >&2
                    sleep "$sleep_sec"
                    n=$((n + 1))
                  done
                }
                docker_login_one() {
                  printf '%s' "$REGISTRY_PASSWORD" | docker login "$1" --username "$REGISTRY_USER" --password-stdin >/dev/null
                }
                trap 'for h in $LOGIN_HOSTS; do docker logout "$h" >/dev/null 2>&1 || true; done; rm -rf "$DOCKER_CONFIG"' EXIT
                for h in $LOGIN_HOSTS; do
                  retry_cmd "docker login $h" 5 5 -- docker_login_one "$h"
                done
                for b in $PRECHECK_IMAGES; do
                  if ! retry_cmd "docker manifest inspect $b" 3 5 -- \
                      sh -c 'docker manifest inspect "$1" >/dev/null 2>&1' _ "$b"; then
                    echo "ERROR: 基础镜像不存在，或没有权限拉取：$b" >&2
                    echo "       先按 resources/go-base/build-base.sh 备好，或在项目 build.goBuildImage / build.runtimeImage 里指定别的。" >&2
                    exit 1
                  fi
                done
                # worker /bin/sh 是 dash：不用 bash 数组，用 set -- 传额外 build-arg
                set --
                if [ -s .go-image.args ]; then
                  while IFS= read -r line || [ -n "$line" ]; do
                    [ -n "$line" ] || continue
                    set -- "$@" "$line"
                  done < .go-image.args
                fi

                if [ -n "$BINARIES" ]; then
                  # 薄 COPY：worker 交叉编译 → 仓内 Dockerfile 只 COPY app/
                  rm -rf app && mkdir -p app
                  echo "compile GOARCH=${GOARCH} targets: ${BINARIES}"
                  docker run --rm --network=host \
                    -e CGO_ENABLED=0 -e GOOS=linux -e GOARCH="$GOARCH" -e GOFLAGS=-mod=readonly \
                    -e GOPROXY="${GOPROXY:-https://goproxy.cn,direct}" \
                    -e BINARIES -e ENTRY -e LOOP -e HOST_UID="$(id -u)" -e HOST_GID="$(id -g)" \
                    -v "$PWD":/src -v go-image-mod-cache:/go/pkg/mod -v go-image-build-cache:/root/.cache/go-build \
                    -w /src "$GO_IMAGE" sh -c '
                      set -eu
                      git config --global --add safe.directory /src || true
                      mkdir -p /src/app
                      for b in $BINARIES; do
                        go build -trimpath -buildvcs=false -ldflags "-s -w" -o "/src/app/${b%%:*}" "${b#*:}"
                      done
                      if [ "$LOOP" = "1" ]; then
                        mkdir -p /tmp/loop
                        cp /src/.go-image-loop.go /tmp/loop/main.go
                        ( cd /tmp/loop && GO111MODULE=off GOFLAGS= go build -trimpath -buildvcs=false -ldflags "-s -w" -o /src/app/loop main.go )
                      fi
                      ln -sf "/app/${ENTRY}" /src/app/entrypoint
                      chown -R "$HOST_UID:$HOST_GID" /src/app'
                  echo "docker buildx ${IMAGE} platform=${PLATFORM} -f ${DOCKERFILE} (thin COPY)"
                  docker_build --platform "$PLATFORM" -f "$DOCKERFILE" \
                    --build-arg RUNTIME_IMAGE="$RUNTIME_IMAGE" --build-arg REVISION="$REVISION" --build-arg GIT_SHA="$GIT_SHA" \
                    "$@" -t "$IMAGE" "$CONTEXT"
                else
                  # 仓内多阶段：整份 Dockerfile 编译。GO_FROM_DOCKERFILE=1 时不传 GO_IMAGE，用 Dockerfile 默认。
                  echo "docker buildx ${IMAGE} platform=${PLATFORM} -f ${DOCKERFILE} (repo Dockerfile, no pre-compile, goFromDockerfile=${GO_FROM_DOCKERFILE})"
                  if [ "${GO_FROM_DOCKERFILE}" = "1" ]; then
                    docker_build --platform "$PLATFORM" -f "$DOCKERFILE" \
                      --build-arg RUNTIME_IMAGE="$RUNTIME_IMAGE" \
                      --build-arg GOARCH="$GOARCH" --build-arg REVISION="$REVISION" --build-arg GIT_SHA="$GIT_SHA" \
                      "$@" -t "$IMAGE" "$CONTEXT"
                  else
                    docker_build --platform "$PLATFORM" -f "$DOCKERFILE" \
                      --build-arg GO_IMAGE="$GO_IMAGE" --build-arg RUNTIME_IMAGE="$RUNTIME_IMAGE" \
                      --build-arg GOARCH="$GOARCH" --build-arg REVISION="$REVISION" --build-arg GIT_SHA="$GIT_SHA" \
                      "$@" -t "$IMAGE" "$CONTEXT"
                  fi
                fi
                echo "docker push ${IMAGE}"
                retry_cmd "docker push ${IMAGE}" 5 5 -- docker_push_with_blob_repair "$IMAGE"
            '''
        }
    }
}
def retagPush(Map e, String from, String to) {
    writeFile file: '.docker-push-repair.sh', text: libraryResource('scripts/docker-push-repair.sh')
    withCredentials([usernamePassword(credentialsId: e.registryCredential, usernameVariable: 'REGISTRY_USER', passwordVariable: 'REGISTRY_PASSWORD')]) {
        withEnv(["FROM_IMAGE=${from}", "TO_IMAGE=${to}", "HOST=${e.registryHost}"]) {
            sh '''
                set -euo pipefail
                export DOCKER_CONFIG="$(mktemp -d)"
                . ./.docker-push-repair.sh
                retry_cmd() {
                  label=$1; max=$2; backoff=$3; shift 3
                  [ "${1-}" = "--" ] && shift
                  n=1
                  while :; do
                    if "$@"; then
                      return 0
                    fi
                    if [ "$n" -ge "$max" ]; then
                      echo "ERROR: ${label} failed after ${max} attempts" >&2
                      return 1
                    fi
                    sleep_sec=$((backoff * n))
                    echo "WARN: ${label} failed (attempt ${n}/${max}), sleep ${sleep_sec}s then retry" >&2
                    sleep "$sleep_sec"
                    n=$((n + 1))
                  done
                }
                docker_login_one() {
                  printf '%s' "$REGISTRY_PASSWORD" | docker login "$1" --username "$REGISTRY_USER" --password-stdin >/dev/null
                }
                trap 'docker logout "$HOST" >/dev/null 2>&1 || true; rm -rf "$DOCKER_CONFIG"' EXIT
                retry_cmd "docker login $HOST" 5 5 -- docker_login_one "$HOST"
                docker tag "$FROM_IMAGE" "$TO_IMAGE"
                retry_cmd "docker push $TO_IMAGE" 5 5 -- docker_push_with_blob_repair "$TO_IMAGE"
            '''
        }
    }
}

/** 构建上下文里补 .dockerignore，防止把 .git、.env 打进镜像。 */
def prepareContext(Map b) {
    def mine = libraryResource('go/.dockerignore')
    def path = (b.context && b.context != '.') ? "${b.context}/.dockerignore" : '.dockerignore'
    def cur = fileExists(path) ? readFile(path) : ''
    if (!cur.contains('# go-image')) {
        writeFile file: path, text: cur + (cur && !cur.endsWith('\n') ? '\n' : '') + '# go-image: 流水线补充\n' + mine
    }
}

/** 两张镜像（不同架构）里的入口程序，Go 版本和依赖模块必须一致。 */
def compareImages(Map img, String testImage, String prodImage, String testPlatform = null, String prodPlatform = null) {
    def test = img.envs.test
    def entry = test.build.entry
    def testPlat = testPlatform ?: test.platform
    def prodPlat = prodPlatform ?: img.envs.prod.platform
    writeFile file: '.go-image-cmp.sh', text: '''#!/bin/sh
set -eu
for f in test prod; do
  go version -m "/cmp/${f}.bin" | awk 'NR==1{sub(/^[^:]*: /,""); print; next} /^\\t(path|mod|dep|=>)\\t/{print}' > "/tmp/${f}.txt"
done
if diff /tmp/test.txt /tmp/prod.txt; then
  echo "COMPARE_OK $(head -1 /tmp/test.txt) deps=$(grep -c . /tmp/test.txt)"
else
  echo "COMPARE_FAIL 两张镜像的 Go 版本或依赖模块不一致" >&2
  exit 1
fi
'''
    withEnv([
        "TEST_IMAGE=${testImage}", "PROD_IMAGE=${prodImage}",
        "TEST_PLATFORM=${testPlat}", "PROD_PLATFORM=${prodPlat}",
        "ENTRY=${entry}", "GO_IMAGE=${env.CD_GO_IMAGE ?: test.goBuildImage}",
    ]) {
        sh '''
            set -euo pipefail
            rm -rf .go-image-cmp && mkdir -p .go-image-cmp
            for p in test prod; do
              if [ "$p" = test ]; then img="$TEST_IMAGE"; plat="$TEST_PLATFORM"; else img="$PROD_IMAGE"; plat="$PROD_PLATFORM"; fi
              cid=$(docker create --platform "$plat" "$img")
              docker cp "$cid:/app/$ENTRY" ".go-image-cmp/$p.bin"
              docker rm "$cid" >/dev/null
            done
            cp .go-image-cmp.sh .go-image-cmp/cmp.sh
            docker run --rm -v "$PWD/.go-image-cmp:/cmp:ro" "$GO_IMAGE" sh /cmp/cmp.sh
        '''
    }
}
