// 统一镜像存在性检查与复用计划。
//
// 第一阶段：按轨道判断 + 严格区分 404 与登录/网络错误。
// 第二阶段：内容指纹（sourceHash）命中任务 image-cache.json 时，直接复用旧 <sha7>-<arch>（方式 A）。
//
// 规则：
//   - FORCE_BUILD=true：当作不存在，强制跑 CI 并重新构建。
//   - 测轨（CD_TRACK=test）：只检查/要求 test.arch；不提前检查或构建 prod.arch。
//   - 正式轨（CD_TRACK=prod）/ BUILD_ONLY=true / buildPlatforms=both：同时检查/要求 prod.arch（或跨仓目标镜像）。
//   - docker manifest inspect 只有在明确 404 / manifest unknown / not found 时才返回「不存在」；
//     登录失败、网络超时、DNS 失败、权限拒绝、5xx 等其他错误直接 error()，避免误触发重打。

def call(Map img, Map opts = [:]) {
    return plan(img, opts)
}

def plan(Map img, Map opts = [:]) {
    def sha = (opts.shortSha ?: env.GIT_SHA ?: '').toString().trim()
    if (!sha) {
        error('GIT_SHA 为空，无法计算镜像标签')
    }
    def shortSha = sha.length() > 7 ? sha.substring(0, 7) : sha
    def test = img.envs.test
    def prod = img.envs.prod
    def mode = (img.buildPlatforms ?: 'auto').toString()
    def forceBuild = (opts.forceBuild == true || env.CD_FORCE_BUILD == 'true')
    def buildOnly = (opts.buildOnly == true || env.BUILD_ONLY == 'true')
    def track = (opts.track ?: env.CD_TRACK ?: '').toString().trim()
    def buildProdArch = (track == 'prod' || buildOnly || mode == 'both')
    def sameRepo = (test.imageRepo == prod.imageRepo)
    def sourceHash = (opts.sourceHash ?: env.CD_SOURCE_HASH ?: '').toString().trim()
    def cache = (opts.cache instanceof Map) ? opts.cache : [version: 1, entries: [:]]
    def reuseBy = ''
    def reusedShortSha = ''

    def testImage = "${test.imageRepo}:${shortSha}-${test.arch}".toString()
    def prodImage = (test.arch == prod.arch && sameRepo)
        ? testImage
        : "${prod.imageRepo}:${shortSha}-${prod.arch}".toString()

    def testExists = false
    def prodExists = false
    if (forceBuild) {
        echo "FORCE_BUILD=true，忽略仓库里已有镜像，强制验证并构建：${testImage}" + (buildProdArch && prodImage != testImage ? " / ${prodImage}" : '')
    } else {
        testExists = exists(test, testImage)
        if (test.arch == prod.arch && sameRepo) {
            prodExists = testExists
        } else if (buildProdArch) {
            prodExists = exists(prod, prodImage)
        }
    }

    def needOther = (mode == 'both' && test.arch == prod.arch)
    def otherArch = ''
    def otherImage = ''
    def otherExists = false
    if (needOther) {
        otherArch = test.arch == 'amd64' ? 'arm64' : 'amd64'
        otherImage = "${test.imageRepo}:${shortSha}-${otherArch}".toString()
        otherExists = forceBuild ? false : exists(test, otherImage)
    }

    def extras = []
    (test?.build?.extraImages ?: []).each { ex ->
        if (!ex?.placeholder || !ex?.dockerfile || !ex?.imageRepo) {
            error('build.extraImages 缺少 placeholder / dockerfile / imageRepo')
        }
        def exTestImg = "${ex.imageRepo}:${shortSha}-${test.arch}".toString()
        def exProdRepo = ex.prodImageRepo ?: ex.imageRepo
        def exSameRepo = (ex.imageRepo == exProdRepo)
        def exProdImg = (test.arch == prod.arch && exSameRepo)
            ? exTestImg
            : "${exProdRepo}:${shortSha}-${prod.arch}".toString()

        def exTestEnv = new LinkedHashMap(test)
        exTestEnv.imageRepo = ex.imageRepo
        exTestEnv.registryHost = ex.imageRepo.split('/')[0]

        def exProdEnv = new LinkedHashMap(prod)
        exProdEnv.imageRepo = exProdRepo
        exProdEnv.registryHost = exProdRepo.split('/')[0]

        def exTestExists = false
        def exProdExists = false
        if (!forceBuild) {
            exTestExists = exists(exTestEnv, exTestImg)
            if (test.arch == prod.arch && exSameRepo) {
                exProdExists = exTestExists
            } else if (buildProdArch) {
                exProdExists = exists(exProdEnv, exProdImg)
            }
        }
        extras << [
            spec        : ex,
            sameRepo    : exSameRepo,
            testImage   : exTestImg,
            prodImage   : exProdImg,
            testExists  : exTestExists,
            prodExists  : exProdExists,
        ]
    }

    def allExist = !forceBuild &&
        testExists &&
        (!buildProdArch || prodExists) &&
        (!needOther || otherExists) &&
        extras.every { it.testExists && (!buildProdArch || it.prodExists) }

    // 第二阶段：当前 sha 标签未齐，但内容指纹命中缓存 → 复用旧镜像 tag
    if (!allExist && !forceBuild && sourceHash) {
        def entry = null
        if (cache.entries instanceof Map) {
            entry = cache.entries[sourceHash]
        }
        if (entry instanceof Map && entry.images instanceof Map) {
            def imgs = entry.images
            def candTest = imgs["${test.imageRepo}|${test.arch}".toString()]
            def candProd = (test.arch == prod.arch && sameRepo)
                ? candTest
                : imgs["${prod.imageRepo}|${prod.arch}".toString()]
            def candOther = needOther ? imgs["${test.imageRepo}|${otherArch}".toString()] : null
            def ok = candTest && exists(test, candTest.toString())
            if (ok && buildProdArch && prodImage != testImage) {
                ok = candProd && exists(prod, candProd.toString())
            } else if (ok && test.arch == prod.arch && sameRepo) {
                candProd = candTest
            }
            if (ok && needOther) {
                ok = candOther && exists(test, candOther.toString())
            }
            def newExtras = []
            if (ok) {
                for (def item : extras) {
                    def ex = item.spec
                    def exTestEnv = new LinkedHashMap(test)
                    exTestEnv.imageRepo = ex.imageRepo
                    exTestEnv.registryHost = ex.imageRepo.split('/')[0]
                    def exCandTest = imgs["${ex.imageRepo}|${test.arch}".toString()]
                    def exProdRepo = ex.prodImageRepo ?: ex.imageRepo
                    def exCandProd = (test.arch == prod.arch && (ex.imageRepo == exProdRepo))
                        ? exCandTest
                        : imgs["${exProdRepo}|${prod.arch}".toString()]
                    if (!exCandTest || !exists(exTestEnv, exCandTest.toString())) {
                        ok = false
                        break
                    }
                    if (buildProdArch && exCandProd != exCandTest) {
                        def exProdEnv = new LinkedHashMap(prod)
                        exProdEnv.imageRepo = exProdRepo
                        exProdEnv.registryHost = exProdRepo.split('/')[0]
                        if (!exCandProd || !exists(exProdEnv, exCandProd.toString())) {
                            ok = false
                            break
                        }
                    } else {
                        exCandProd = exCandTest
                    }
                    newExtras << (item + [
                        testImage : exCandTest.toString(),
                        prodImage : exCandProd.toString(),
                        testExists: true,
                        prodExists: true,
                    ])
                }
            }
            if (ok) {
                testImage = candTest.toString()
                prodImage = (candProd ?: candTest).toString()
                if (needOther) {
                    otherImage = candOther.toString()
                    otherExists = true
                }
                testExists = true
                prodExists = true
                extras = newExtras ?: extras
                allExist = true
                reuseBy = 'content-hash'
                reusedShortSha = (entry.shortSha ?: '').toString()
                echo "[image-reuse] content-hash=${sourceHash} -> ${reusedShortSha ?: '?'} (skip CI/build, keep deploy assets from HEAD)"
            } else {
                echo "[image-cache] hash=${sourceHash} 有记录但镜像不齐/已删，回退正常构建"
            }
        }
    }

    def summary = "track=${track ?: '?'} buildProdArch=${buildProdArch} test=${testImage}(${testExists ? 'exists' : 'miss'})"
    if (buildProdArch && prodImage != testImage) {
        summary += " prod=${prodImage}(${prodExists ? 'exists' : 'miss'})"
    } else if (!buildProdArch && prodImage != testImage) {
        summary += " prod=${prodImage}(skip-on-test-track)"
    }
    if (needOther) {
        summary += " other=${otherImage}(${otherExists ? 'exists' : 'miss'})"
    }
    if (extras) {
        summary += " extras=${extras.collect { it.testImage + ':' + (it.testExists ? 'ok' : 'miss') + (buildProdArch && it.prodImage != it.testImage ? '/' + it.prodImage + ':' + (it.prodExists ? 'ok' : 'miss') : '') }.join(',')}"
    }
    if (sourceHash) {
        summary += " sourceHash=${sourceHash}"
    }
    if (reuseBy) {
        summary += " reuseBy=${reuseBy}"
    }
    echo "[image-check] ${summary} => allExist=${allExist}"

    return [
        shortSha      : shortSha,
        forceBuild    : forceBuild,
        buildOnly     : buildOnly,
        track         : track,
        mode          : mode,
        buildProdArch : buildProdArch,
        sameRepo      : sameRepo,
        testImage     : testImage,
        prodImage     : prodImage,
        testExists    : testExists,
        prodExists    : prodExists,
        needOther     : needOther,
        otherArch     : otherArch,
        otherImage    : otherImage,
        otherExists   : otherExists,
        extras        : extras,
        allExist      : allExist,
        sourceHash    : sourceHash,
        reuseBy       : reuseBy,
        reusedShortSha: reusedShortSha,
    ]
}

/** 把计划中的镜像名写入环境变量，供部署/通知/artifact.txt 使用。 */
def applyEnv(Map img, Map plan) {
    env.CD_TEST_IMAGE = plan.testImage
    env.CD_IMAGE = plan.testImage
    env.CD_PROD_IMAGE = plan.prodImage
    if (plan.extras) {
        env.CD_TEST_EXTRA_IMAGES = plan.extras.collect { "${it.spec.placeholder}|${it.testImage}" }.join('\n')
        env.CD_PROD_EXTRA_IMAGES = plan.extras.collect { "${it.spec.placeholder}|${it.prodImage}" }.join('\n')
    } else if (img.envs?.test?.build?.containsKey('extraImages')) {
        env.CD_TEST_EXTRA_IMAGES = ''
        env.CD_PROD_EXTRA_IMAGES = ''
    }
    if (img.envs.backup) {
        if (img.envs.backup.arch != img.envs.prod.arch) {
            error("备用环境架构 ${img.envs.backup.arch} 与正式 ${img.envs.prod.arch} 不一致，备用服复用正式镜像，必须同架构")
        }
        env.CD_BACKUP_IMAGE = plan.prodImage
    }
    echo "镜像 test=${env.CD_TEST_IMAGE} prod=${env.CD_PROD_IMAGE}"
}

/**
 * 仓库里是否已有这个镜像标签（私有仓先登录，带重试）。
 * - FORCE_BUILD=true：返回 false（强制重打）。
 * - 明确 404 / manifest unknown / no such manifest：返回 false。
 * - 登录失败、网络/DNS/TLS 超时、权限拒绝、5xx 等非 404 错误：直接 error()，绝不静默重打。
 */
def exists(Map e, String image) {
    if (env.CD_FORCE_BUILD == 'true') {
        echo "FORCE_BUILD=true，忽略仓库里已有的 ${image}"
        return false
    }
    def resText = ''
    def status = 'ERROR'
    withCredentials([usernamePassword(credentialsId: e.registryCredential, usernameVariable: 'REGISTRY_USER', passwordVariable: 'REGISTRY_PASSWORD')]) {
        withEnv(["REG_HOST=${e.registryHost}", "IMG=${image}"]) {
            resText = sh(returnStdout: true, script: '''
                set +x
                set -u
                DOCKER_CONFIG="$(mktemp -d)"
                export DOCKER_CONFIG
                cleanup() {
                  docker logout "$REG_HOST" >/dev/null 2>&1 || true
                  rm -rf "$DOCKER_CONFIG"
                }
                trap cleanup EXIT

                login_ok=0
                login_out=""
                n=1
                while [ "$n" -le 3 ]; do
                  if login_out=$(printf '%s' "$REGISTRY_PASSWORD" | docker login "$REG_HOST" --username "$REGISTRY_USER" --password-stdin 2>&1); then
                    login_ok=1
                    break
                  fi
                  echo "WARN: docker login ${REG_HOST} failed (attempt ${n}/3): $(printf '%s' "$login_out" | tr '\n' ' ' | cut -c1-240)" >&2
                  if [ "$n" -lt 3 ]; then sleep $((3 * n)); fi
                  n=$((n + 1))
                done
                if [ "$login_ok" -ne 1 ]; then
                  echo "IMAGE_STATUS=LOGIN_ERROR"
                  printf '%s\n' "$login_out" | head -n 5
                  exit 0
                fi

                classify_inspect() {
                  # $1=rc $2=combined output
                  if [ "$1" -eq 0 ]; then
                    echo "EXISTS"
                    return 0
                  fi
                  out_lower=$(printf '%s' "$2" | tr '[:upper:]' '[:lower:]')
                  # 先排除认证、网络、超时、工具缺失、服务端 5xx/429，绝不当成 404
                  if printf '%s' "$out_lower" | grep -Eq 'unauthorized|authentication required|access denied|denied:|forbidden|tls:|x509:|no such host|temporary failure|name resolution|connection refused|connection reset|i/o timeout|timed out|deadline exceeded|network is unreachable|bad gateway|service unavailable|internal server error|too many requests|command not found|docker: not found|cannot connect to the docker daemon|no route to host|eof$'; then
                    echo "ERROR"
                    return 0
                  fi
                  # 再识别明确的 404 / manifest unknown（避免匹配 commit sha 里的 404）
                  # 火山引擎 CR：unknown: artifact <id>__<repo>:<tag> not found
                  if printf '%s' "$out_lower" | grep -Eq 'no such manifest|manifest unknown|manifest_unknown|name unknown|name_unknown|repository does not exist|manifest for .* not found|artifact [^[:space:]]+ not found|unknown: artifact|404 not found|status[^0-9]*404|http[^0-9]*404'; then
                    echo "MISSING"
                    return 0
                  fi
                  echo "ERROR"
                }

                n=1
                last_out=""
                final_status="ERROR"
                while [ "$n" -le 3 ]; do
                  set +e
                  last_out=$(docker manifest inspect "$IMG" 2>&1)
                  rc=$?
                  set -e
                  final_status=$(classify_inspect "$rc" "$last_out")
                  if [ "$final_status" = "EXISTS" ] || [ "$final_status" = "MISSING" ]; then
                    break
                  fi
                  echo "WARN: docker manifest inspect ${IMG} failed (attempt ${n}/3, rc=${rc}): $(printf '%s' "$last_out" | tr '\n' ' ' | cut -c1-240)" >&2
                  if [ "$n" -lt 3 ]; then sleep $((3 * n)); fi
                  n=$((n + 1))
                done
                echo "IMAGE_STATUS=${final_status}"
                if [ "$final_status" = "ERROR" ]; then
                  printf '%s\n' "$last_out" | head -n 5
                fi
            ''').trim()
        }
    }
    def lines = resText ? resText.readLines() : []
    def statusLine = lines.find { it.startsWith('IMAGE_STATUS=') }
    status = statusLine ? statusLine.substring('IMAGE_STATUS='.length()).trim() : 'ERROR'
    def detail = lines.findAll { !it.startsWith('IMAGE_STATUS=') }.join(' | ').trim()
    if (status == 'EXISTS') {
        return true
    }
    if (status == 'MISSING') {
        return false
    }
    if (status == 'LOGIN_ERROR') {
        error("检查镜像前登录仓库失败（${e.registryHost}），为避免误触发重打已终止。详情：${detail ?: '无输出'}")
    }
    error("检查镜像是否存在失败（非明确 404，为避免误触发重打已终止）：${image}。详情：${detail ?: '无输出'}")
}
