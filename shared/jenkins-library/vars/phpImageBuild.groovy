// 在 build worker 上打 PHP 镜像并推仓库。当前目录必须是检出的这次提交。
// 标签：<repo>:<git-sha7>-<arch>。同一 commit + 同一 Dockerfile → 标签确定，仓库里已有就跳过。
//
// 镜像由业务仓根 Dockerfile 构建，基础镜像用 ARG TARGETARCH 选，所以 amd64 / arm64 共用一份 Dockerfile。
// 构建前保证 vendor 在构建上下文里（Dockerfile 是 COPY . .）：没有就 composer install --no-dev。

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

    // vendor 准备只做一次，而且只在真的要构建时才做（先查镜像，省掉几分钟 composer）
    def prepared = false
    if (plan.testExists) {
        echo "skip build（已存在）: ${testImage}"
    } else {
        prepareBuild(test)
        prepared = true
        buildOne(test, testImage)
    }

    if (test.arch != prod.arch) {
        if (sameRepo) {
            if (!buildProdArch) {
                echo "skip build（测试轨道暂不打正式架构 ${prod.arch}）: ${prodImage}"
            } else if (plan.prodExists) {
                echo "skip build（已存在）: ${prodImage}"
            } else {
                if (!prepared) {
                    prepareBuild(prod)
                    prepared = true
                }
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
            if (!prepared) {
                prepareBuild(test)
                prepared = true
            }
            buildOne(e, otherImage)
        }
    }

    cdImageCheck.applyEnv(img, plan)
}

/** 构建前的一次性准备：vendor 与 .dockerignore。 */
def prepareBuild(Map e) {
    ensureVendor(e)
    prepareContext(e)
}

/** 仓库里是否已有这个镜像标签（委托 cdImageCheck，明确 404 才返回 false）。 */
def imageExists(Map e, String image) {
    return cdImageCheck.exists(e, image)
}

/** 构建上下文必须有 vendor（Dockerfile 是 COPY . .），且不能带 dev 包。
 *  容器以当前用户身份跑（--user），否则 composer 里对 dev-master 的 git 操作会因为
 *  "dubious ownership" 被拒，表现为 composer 长时间无输出。 */
def ensureVendor(Map e) {
    def composerImage = (e.build?.composerImage ?: 'moyoung-cn-guangzhou.cr.volces.com/service/php-ci:composer2-r1-amd64').toString()
    withEnv(["COMPOSER_IMAGE=${composerImage}"]) {
        sh '''
            set -euo pipefail
            vendor_is_dev() { grep -Eq '"dev"[[:space:]]*:[[:space:]]*true' vendor/composer/installed.json 2>/dev/null; }
            drop_vendor() {
              rm -rf vendor 2>/dev/null && return 0
              # CI 容器以 root 写的 vendor，agent 用户删不掉：用容器以 root 删
              docker run --rm -v "$PWD":/app -w /app \
                --entrypoint rm "$COMPOSER_IMAGE" -rf /app/vendor
              test ! -e vendor
            }
            if [ -f vendor/autoload.php ] && [ -f vendor/composer/installed.json ]; then
              if ! vendor_is_dev; then
                echo "vendor ready (no-dev)"
                exit 0
              fi
              echo "vendor 里有 dev 包，重建"
              drop_vendor
            fi
            echo "composer install --no-dev（宿主 arch，产物与架构无关）"
            # 少数 dev-master 包在 lock 里是 api.github.com 的 zip，国内直连会卡住；
            # 临时把这些 URL 改走 GitHub 代理，装完立刻还原（lock 的 content-hash 只覆盖 composer.json）
            LOCK_BAK=/tmp/composer.lock.bak
            restore_lock() {
              if [ -f "$LOCK_BAK" ]; then cp -p "$LOCK_BAK" composer.lock; rm -f "$LOCK_BAK"; echo "composer.lock restored"; fi
            }
            trap restore_lock EXIT
            # CI 若未还原 lock，可能残留 file:///… 预取路径；先尽量回到 git 版再预取
            if grep -q 'composer-dists-prefetch' composer.lock 2>/dev/null; then
              echo "composer.lock: 发现残留 file:// 预取 URL，尝试 git checkout 还原"
              git checkout -- composer.lock 2>/dev/null || true
            fi
            if grep -q 'mirrors.cloud.tencent.com/repository/composer' composer.lock 2>/dev/null; then
              [ -f "$LOCK_BAK" ] || cp -p composer.lock "$LOCK_BAK"
              echo "composer.lock: 腾讯云 dist 改 HTTP/1.1 预取"
              PREFETCH_DIR="$PWD/.composer-dists-prefetch"
              mkdir -p "$PREFETCH_DIR"
              if [ ! -f .ci/composer-prefetch-tencent.php ]; then
                echo "WARN: 缺少 .ci/composer-prefetch-tencent.php，腾讯云 dist 预取跳过"
              else
                # 用 php-ci 容器预取（宿主不一定有 php；--network=host + HTTP/1.1）
                # 已有 zip 会复用，CI 阶段写过 .composer-dists-prefetch 时可跳过下载
                docker run --rm --network=host -v "$PWD":/app -w /app "$COMPOSER_IMAGE" \
                  php .ci/composer-prefetch-tencent.php composer.lock /app/.composer-dists-prefetch 'file:///app/.composer-dists-prefetch'
              fi
            fi
            if grep -q 'https://api.github.com/repos/' composer.lock 2>/dev/null; then
              PROXY=""
              for p in https://gh-proxy.com/ https://ghfast.top/; do
                if curl -fsS -o /dev/null -m 8 "${p}https://api.github.com/repos/kosinix/grafika/zipball/211f61f" 2>/dev/null; then
                  PROXY="$p"; break
                fi
              done
              if [ -n "$PROXY" ]; then
                [ -f "$LOCK_BAK" ] || cp -p composer.lock "$LOCK_BAK"
                sed -i "s|https://api.github.com/|${PROXY}https://api.github.com/|g; s|https://github.com/|${PROXY}https://github.com/|g" composer.lock
                echo "composer.lock: GitHub 包改走 ${PROXY}"
              else
                echo "WARN: GitHub 代理不可用，直连下载 dev 包（可能很慢）"
              fi
            fi
            docker run --rm --network=host --user "$(id -u):$(id -g)" \
              -e HOME=/tmp -e COMPOSER_HOME=/tmp/composer-home \
              -e COMPOSER_CACHE_DIR=/tmp/composer-cache \
              -e COMPOSER_ALLOW_SUPERUSER=1 -e COMPOSER_PROCESS_TIMEOUT=900 \
              -v "$PWD":/app -w /app "$COMPOSER_IMAGE" \
              bash -lc '
                set -euo pipefail
                mkdir -p "$COMPOSER_HOME"
                git config --global --add safe.directory /app || true
                git config --global --add safe.directory "*" || true
                composer config -g repos.packagist composer https://mirrors.aliyun.com/composer/ || true
                composer config -g github-protocols https
                composer config -g process-timeout 900
                for i in 1 2 3; do
                  composer install --no-interaction --prefer-dist --no-dev \
                    --optimize-autoloader --ignore-platform-reqs --no-progress && break
                  echo "composer attempt $i failed, retry"
                  sleep 5
                done
                test -f vendor/autoload.php
              '
        '''
    }
}

/** .dockerignore 若排除了 vendor，构建上下文里补回来。 */
def prepareContext(Map e) {
    def path = (e.build?.context && e.build.context != '.') ? "${e.build.context}/.dockerignore" : '.dockerignore'
    def cur = fileExists(path) ? readFile(path) : ''
    if (!cur.contains('!vendor')) {
        writeFile file: path, text: cur + (cur && !cur.endsWith('\n') ? '\n' : '') +
            '# php-image: vendor 必须进构建上下文\n!vendor\n!vendor/**\n'
        echo "dockerignore: 补充 !vendor（${path}）"
    }
}

def buildOne(Map e, String image) {
    def b = e.build
    if (!b.dockerfile || !fileExists(b.dockerfile)) {
        error("找不到业务仓 Dockerfile：${b.dockerfile ?: 'Dockerfile'}")
    }
    // deploy.buildArgs → tmp/php-image.args（一行 K=V）；勿写工作区根，避免 COPY . . 打进镜像
    def argLines = []
    (b.buildArgs instanceof Map ? b.buildArgs : [:]).each { k, v ->
        def key = k?.toString()?.trim()
        if (key) {
            argLines << "${key}=${v}".toString()
        }
    }
    def argsFile = "${pwd(tmp: true)}/php-image.args"
    writeFile file: argsFile, text: argLines ? (argLines.join('\n') + '\n') : ''
    writeFile file: '.docker-push-repair.sh', text: libraryResource('scripts/docker-push-repair.sh')
    withCredentials([usernamePassword(credentialsId: e.registryCredential, usernameVariable: 'REGISTRY_USER', passwordVariable: 'REGISTRY_PASSWORD')]) {
        def gitSha7 = (env.GIT_SHA ?: '').toString().trim()
        if (gitSha7.length() > 7) { gitSha7 = gitSha7.substring(0, 7) }
        withEnv([
            "IMAGE=${image}", "PLATFORM=${e.platform}", "DOCKERFILE=${b.dockerfile}",
            "CONTEXT=${b.context ?: '.'}", "REGISTRY_HOST=${e.registryHost}",
            "GIT_SHA=${gitSha7}", "PHP_IMAGE_ARGS=${argsFile}",
        ]) {
            sh '''
                set -euo pipefail
                export DOCKER_CONFIG="$(mktemp -d)"
                . ./.docker-push-repair.sh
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
                  label=$1; max=$2; backoff=$3; shift 3
                  [ "${1-}" = "--" ] && shift
                  n=1
                  while :; do
                    if "$@"; then return 0; fi
                    if [ "$n" -ge "$max" ]; then
                      echo "ERROR: ${label} failed after ${max} attempts" >&2
                      return 1
                    fi
                    sleep_sec=$((backoff * n))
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
                # worker /bin/sh 是 dash：额外 build-arg 用 set --，不用 bash 数组
                set --
                if [ -s "$PHP_IMAGE_ARGS" ]; then
                  while IFS= read -r line || [ -n "$line" ]; do
                    [ -n "$line" ] || continue
                    set -- "$@" "--build-arg=${line}"
                  done < "$PHP_IMAGE_ARGS"
                fi
                # 基础镜像由 Dockerfile 的 ARG TARGETARCH 选，平台只决定 TARGETARCH；buildArgs 可盖掉 ARG（如 PHP_IMAGE）
                echo "buildx build ${IMAGE} platform=${PLATFORM} -f ${DOCKERFILE}"
                retry_cmd "buildx build ${IMAGE}" 2 5 -- \
                  "$BUILDX_BIN" build --load --pull --network=host --platform "$PLATFORM" \
                    -f "$DOCKERFILE" --build-arg GIT_SHA="$GIT_SHA" "$@" -t "$IMAGE" "$CONTEXT"
                echo "docker push ${IMAGE}"
                retry_cmd "docker push ${IMAGE}" 5 5 -- docker_push_with_blob_repair "$IMAGE"
            '''
        }
    }
}

def retagPush(Map e, String from, String to) {
    writeFile file: '.docker-push-repair.sh', text: libraryResource('scripts/docker-push-repair.sh')
    withCredentials([usernamePassword(credentialsId: e.registryCredential, usernameVariable: 'REGISTRY_USER', passwordVariable: 'REGISTRY_PASSWORD')]) {
        withEnv(["FROM_IMAGE=${from}", "TO_IMAGE=${to}", "REGISTRY_HOST=${e.registryHost}"]) {
            sh '''
                set -euo pipefail
                export DOCKER_CONFIG="$(mktemp -d)"
                trap 'docker logout "$REGISTRY_HOST" >/dev/null 2>&1 || true; if [ -n "${FROM_HOST:-}" ] && [ "$FROM_HOST" != "$REGISTRY_HOST" ]; then docker logout "$FROM_HOST" >/dev/null 2>&1 || true; fi; rm -rf "$DOCKER_CONFIG"' EXIT
                . ./.docker-push-repair.sh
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
                docker_push_with_blob_repair "$TO_IMAGE"
            '''
        }
    }
}
