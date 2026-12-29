// 把已推送的镜像部署到目标机：渲染 compose → 上传 → 目标机上 pull + compose up → 健康检查 → 失败回滚。
// 目标机只做 docker pull 和 compose up，不编译、不拉代码。Go / PHP 共用。
//
// 用法：imageDeploy(img, 'test') / imageDeploy(img, 'prod') / imageDeploy(img, 'backup')
//   img 是 goImageSettings / phpImageSettings 的结果；镜像名取 env.CD_TEST_IMAGE / CD_PROD_IMAGE / CD_BACKUP_IMAGE。
//   deploy.composeFile  业务仓 compose（必填）
//   deploy.configDir    业务仓配置目录：目录内除 compose/override/README/health.txt 外的文件，每次覆盖到 stackDir
//   deploy.healthFile   业务仓健康检查清单；空则按 deploy.services 生成

def call(Map img, String envName) {
    def e = img.envs[envName]
    def image = [test: env.CD_TEST_IMAGE, prod: env.CD_PROD_IMAGE, backup: env.CD_BACKUP_IMAGE][envName] ?: ''
    if (!image) {
        error("没有 ${envName} 的镜像名（构建阶段没有跑或失败）")
    }
    // enableProd=false 时生产环境不必有 host / sshCredential / publishPort，也不部署。
    if (envName == 'prod' && img.enableProd == false) {
        echo "enableProd=false，跳过正式"
        return
    }
    if (!e?.host || !e?.sshCredential || !e?.publishPort) {
        error("${envName} 环境缺少 host / sshCredential / publishPort")
    }
    def d = e.deploy
    def migratedByBytebase = (img.migrationMode in ['laravel', 'none'])
        ? false
        : bytebaseMigration(img.project, envName)
    if (migratedByBytebase && d.preDeploy?.migration == true) {
        d = d + [preDeploy: [:]]
    }
    def work = ".image-deploy-${envName}"
    sh "rm -rf '${work}' && mkdir -p '${work}'"

    // 若配置了 secretEnv / secretYaml，在切换/迁移前安全注入目标机配置文件（先确认 composeFile 存在）
    def hasSecretEnv = (e.secretEnv instanceof Map && !e.secretEnv.isEmpty())
    def hasSecretYaml = (e.secretYaml instanceof Map && !e.secretYaml.isEmpty())
    if (hasSecretEnv || hasSecretYaml) {
        if (e.deploy?.composeFile && !fileExists(e.deploy.composeFile)) {
            error("找不到业务仓 compose：${e.deploy.composeFile}（deploy.composeFile）")
        }
        if (hasSecretEnv) {
            cdSecretEnv.inject(
                secretEnv    : e.secretEnv,
                envFile      : e.envFile,
                host         : e.host,
                sshPort      : e.sshPort,
                sshUser      : e.sshUser,
                sshCredential: e.sshCredential,
                backupDir    : "${e.stackDir}/.archive/config",
            )
        }
        if (hasSecretYaml) {
            cdSecretEnv.injectYaml(
                secretYaml   : e.secretYaml,
                stackDir     : e.stackDir,
                host         : e.host,
                sshPort      : e.sshPort,
                sshUser      : e.sshUser,
                sshCredential: e.sshCredential,
                backupDir    : "${e.stackDir}/.archive/config",
            )
        }
    }

    withCredentials([
        sshUserPrivateKey(credentialsId: e.sshCredential, keyFileVariable: 'SSH_KEY', usernameVariable: 'SSH_CRED_USER'),
        usernamePassword(credentialsId: e.registryCredential, usernameVariable: 'REGISTRY_USER', passwordVariable: 'REGISTRY_PASSWORD'),
    ]) {
        withEnv([
            "DEPLOY_HOST=${e.host}", "DEPLOY_PORT=${e.sshPort}", "DEPLOY_USER=${e.sshUser}", "WORK=${work}",
        ]) {
            // 1) 可选挂载：目标机上存在才挂
            env.CD_OPTIONAL_MISSING = ''
            def optional = []
            def optionalSrc = d.mounts.findAll { it.optional == true }.collect { it.src.toString() }
            if (optionalSrc) {
                withEnv(["PROBE=${optionalSrc.join(' ')}"]) {
                    def out = sh(returnStdout: true, script: '''
                        set -euo pipefail
                        ssh -i "$SSH_KEY" -p "$DEPLOY_PORT" -o StrictHostKeyChecking=accept-new -o IdentitiesOnly=yes -o BatchMode=yes -o ConnectTimeout=20 \
                          "${DEPLOY_USER}@${DEPLOY_HOST}" "for p in $PROBE; do [ -e \\"\\$p\\" ] && echo \\"\\$p\\"; done; true"
                    ''').trim()
                    optional = out ? out.readLines().collect { it.trim() }.findAll { it } : []
                    def missing = []
                    optionalSrc.each { s ->
                        if (!optional.contains(s)) {
                            echo "WARN: 可选挂载在目标机上不存在，本次不挂：${s}"
                            missing << s.toString()
                            def mount = d.mounts.find { it.src?.toString() == s.toString() }
                            if (mount?.dst) {
                                missing << mount.dst.toString()
                            }
                        }
                    }
                    env.CD_OPTIONAL_MISSING = missing.join('\n')
                }
            }

            // 2) compose：优先读业务仓文件并注入端口/网关；否则按参数渲染（过渡）
            def composeText
            if (d.composeFile) {
                if (!fileExists(d.composeFile)) {
                    error("找不到业务仓 compose：${d.composeFile}（deploy.composeFile）")
                }
                composeText = renderPlaceholders(readFile(d.composeFile), e, d, portFrom(img, envName))
                // __IMAGE__ 留给 deploy.sh 在发布/回滚时替换
                echo "compose from repo: ${d.composeFile}"
            } else {
                echo 'WARN: 未写 deploy.composeFile（业务仓 compose），临时用 goComposeRender 渲染，新项目请补上'
                composeText = goComposeRender(e, optional)
            }
            writeFile file: "${work}/docker-compose.yaml", text: composeText
            def healthText = d.healthFile && fileExists(d.healthFile)
                ? renderPlaceholders(readFile(d.healthFile), e, d, portFrom(img, envName))
                : healthLines(d.services)
            if (d.healthFile && fileExists(d.healthFile)) {
                echo "health from repo: ${d.healthFile}"
            } else if (d.healthFile) {
                echo "WARN: 业务仓没有 ${d.healthFile}，按 deploy.services 生成（当前 ${d.services?.size() ?: 0} 项）"
            }
            writeFile file: "${work}/health.txt", text: healthText
            def preDeploy = d.preDeploy ?: [:]
            def preArgs = ''
            if (preDeploy.cmd) {
                writeFile file: "${work}/pre-deploy.sh", text: "set -e\n${preDeploy.cmd}\n"
                def args = []
                if (preDeploy.addHostGateway == true) {
                    args << "--add-host=host.docker.internal:host-gateway"
                }
                if (e.envFile) {
                    if (preDeploy.mountEnvAsFile == true) {
                        args << "-v ${e.envFile}:/var/www/html/.env:ro"
                    } else {
                        args << "--env-file ${e.envFile}"
                    }
                }
                d.mounts.each { m ->
                    if (m.optional != true || optional.contains(m.src)) {
                        args << "-v ${m.src}:${m.dst}:${m.mode ?: 'rw'}"
                    }
                }
                preArgs = args.join(' ')
            }
            def filesTxt = ''
            def idx = 0
            // 配置目录：跟代码走，每次发布覆盖到 stackDir（不碰 override）
            if (d.configDir && fileExists(d.configDir)) {
                def skip = ['docker-compose.yaml', 'docker-compose.yml', 'docker-compose.override.yaml',
                            'health.txt', 'README.md', '.dockerignore']
                // ls -1p 给目录加 /，据此排除目录（旧模板在 workspace 里留下的空目录）
                def listing = sh(returnStdout: true, script: "ls -1p '${d.configDir}'").trim()
                def names = listing
                    ? listing.readLines().collect { it.trim() }
                        .findAll { it && !it.endsWith('/') && !skip.contains(it) }
                    : []
                for (def n : names) {
                    idx++
                    def name = "file-${idx}"
                    writeFile file: "${work}/${name}", text: readFile("${d.configDir}/${n}")
                    filesTxt += "${name}|${e.stackDir}/${n}|644\n"
                }
                if (names) {
                    echo "stack config synced: ${names.join(', ')}"
                }
            }
            for (def f : d.files) {
                idx++
                def name = "file-${idx}"
                if (f.content != null) {
                    writeFile file: "${work}/${name}", text: f.content.toString()
                } else {
                    error("deploy.files[${idx - 1}] 要写 content")
                }
                filesTxt += "${name}|${f.dst}|${f.mode ?: '644'}\n"
            }
            writeFile file: "${work}/files.txt", text: filesTxt
            writeFile file: "${work}/deploy.sh", text: libraryResource('deploy.sh')

            def extraImages = (envName == 'test' ? env.CD_TEST_EXTRA_IMAGES : env.CD_PROD_EXTRA_IMAGES) ?: ''
            writeFile file: "${work}/deploy.env", text: envText([
                IMAGE: image, PROJECT: img.project, STACK_DIR: e.stackDir,
                REQUIRE_FILES: d.requireFiles.join(' '),
                HEALTH_WAIT_SEC: d.healthWaitSec, KEEP_IMAGES: d.keepImages,
                PRE_DOCKER_ARGS: preArgs, PRE_NETWORK: (preDeploy.network ?: 'bridge'),
                PUBLISH_PORT: e.publishPort, ENV_FILE: e.envFile,
                VOLUME_ROOT: e.volumeRoot, HOST_GATEWAY: e.hostGateway,
                REGISTRY_HOST: e.registryHost,
                OPTIONAL_MISSING: env.CD_OPTIONAL_MISSING ?: '',
                EXTRA_IMAGES: extraImages,
            ])
            // 3) 上传并执行。仓库账号密码单独放文件（不进 deploy.env），目标机上用完即删
            sh '''
                set +x
                set -euo pipefail
                umask 077
                printf '%s' "$REGISTRY_USER" > "$WORK/registry.user"
                printf '%s' "$REGISTRY_PASSWORD" > "$WORK/registry.pass"
                SSH_OPTS="-i $SSH_KEY -o StrictHostKeyChecking=accept-new -o IdentitiesOnly=yes -o BatchMode=yes -o ConnectTimeout=20"
                REMOTE="${DEPLOY_USER}@${DEPLOY_HOST}"
                if ! RD=$(ssh $SSH_OPTS -p "$DEPLOY_PORT" "$REMOTE" 'mktemp -d /tmp/go-deploy.XXXXXX' 2>"$WORK/ssh.err"); then
                  echo "DEPLOY_FAILED: 节点 ${NODE_NAME:-?} 无法 SSH 到 ${REMOTE}:${DEPLOY_PORT}：$(tr -s '[:space:]' ' ' < "$WORK/ssh.err")"
                  rm -rf "$WORK"
                  exit 255
                fi
                echo "remote dir: $RD  as ${REMOTE}"
                tar -C "$WORK" -cf - . | ssh $SSH_OPTS -p "$DEPLOY_PORT" "$REMOTE" "tar -C '$RD' -xf -"
                set +e
                {
                  ssh $SSH_OPTS -p "$DEPLOY_PORT" "$REMOTE" \
                    "cd '$RD' && set -a && . ./deploy.env && set +a && bash ./deploy.sh; ec=\\$?; rm -rf '$RD'; exit \\$ec"
                  echo $? > "$WORK/ssh.rc"
                } 2>&1 | tee "$WORK/deploy.out"
                ec=$(cat "$WORK/ssh.rc")
                if [ -f "$WORK/deploy.out" ] && grep -q "=== MIGRATION_PREVIEW_BEGIN ===" "$WORK/deploy.out"; then
                  awk '/=== MIGRATION_PREVIEW_BEGIN ===/{flag=1;next}/=== MIGRATION_PREVIEW_END ===/{flag=0}flag' "$WORK/deploy.out" > migration-preview.txt || true
                fi
                rm -rf "$WORK"
                exit $ec
            '''
            if (envName == 'test' && fileExists('migration-preview.txt')) {
                recordMigrationPreview('test')
            } else if (envName == 'test' && !env.CD_MIGRATION_SUMMARY) {
                env.CD_MIGRATION_HAS_CHANGE = 'false'
                env.CD_MIGRATION_SUMMARY = '无数据库变更'
            }
        }
    }
}

def recordMigrationPreview(String envLabel) {
    def previewText = readFile('migration-preview.txt').trim()
    archiveArtifacts artifacts: 'migration-preview.txt', allowEmptyArchive: true
    env.CD_MIGRATION_URL = "${env.BUILD_URL}artifact/migration-preview.txt"
    if (!previewText || previewText.contains('Nothing to migrate')) {
        env.CD_MIGRATION_HAS_CHANGE = 'false'
        env.CD_MIGRATION_SUMMARY = (envLabel == 'prod') ? '无数据库变更（正式库已核对）' : '无数据库变更'
    } else {
        def names = previewText.readLines()
            .collect { it.trim() }
            .findAll { it ==~ /^\d{4}_\d{2}_\d{2}_\d{6}_.+$/ || it.contains('...') }
            .collect { it.replaceAll(/\s*\.{2,}.*$/, '').trim() }
            .findAll { it }
            .unique()
        env.CD_MIGRATION_HAS_CHANGE = 'true'
        def prefix = (envLabel == 'prod') ? '正式库待执行' : '有'
        env.CD_MIGRATION_SUMMARY = names
            ? "${prefix} ${names.size()} 条变更：${names.take(3).join(', ')}${names.size() > 3 ? ' 等' : ''}"
            : "${prefix}数据库变更（请点链接核对 SQL）"
    }
}

def preview(Map img, String envName) {
    def e = img.envs[envName]
    def image = [test: env.CD_TEST_IMAGE, prod: env.CD_PROD_IMAGE][envName] ?: ''
    if (!image || !e?.host || !e?.sshCredential || img.migrationMode != 'laravel') {
        return
    }
    def preDeploy = e.deploy?.preDeploy ?: [:]
    if (!preDeploy.cmd) {
        return
    }
    withCredentials([
        sshUserPrivateKey(credentialsId: e.sshCredential, keyFileVariable: 'SSH_KEY', usernameVariable: 'SSH_CRED_USER'),
        usernamePassword(credentialsId: e.registryCredential, usernameVariable: 'REGISTRY_USER', passwordVariable: 'REGISTRY_PASSWORD'),
    ]) {
        withEnv([
            "DEPLOY_HOST=${e.host}", "DEPLOY_PORT=${e.sshPort}", "DEPLOY_USER=${e.sshUser}",
            "IMAGE=${image}", "REGISTRY_HOST=${e.registryHost}",
            "ENV_FILE=${e.envFile ?: ''}", "PRE_NETWORK=${preDeploy.network ?: 'bridge'}",
        ]) {
            sh '''
                set +x
                set -euo pipefail
                SSH_OPTS="-i $SSH_KEY -o StrictHostKeyChecking=accept-new -o IdentitiesOnly=yes -o BatchMode=yes -o ConnectTimeout=20"
                REMOTE="${DEPLOY_USER}@${DEPLOY_HOST}"
                OUT=$(mktemp)
                trap 'rm -f "$OUT"' EXIT
                {
                  printf '%s\n' "$REGISTRY_PASSWORD" | ssh $SSH_OPTS -p "$DEPLOY_PORT" "$REMOTE" "
                    set -e
                    if ! docker image inspect '$IMAGE' >/dev/null 2>&1; then
                      docker login -u '$REGISTRY_USER' --password-stdin '$REGISTRY_HOST' >/dev/null
                      docker pull '$IMAGE'
                    fi
                    docker run --rm --network '$PRE_NETWORK' --entrypoint /bin/sh \
                      --add-host=host.docker.internal:host-gateway \
                      ${ENV_FILE:+-v $ENV_FILE:/var/www/html/.env:ro} \
                      '$IMAGE' -c 'php artisan migrate --pretend --force'
                  "
                } > "$OUT"
                {
                  echo "=== ${IMAGE} (${DEPLOY_HOST}) 只读预演 ==="
                  cat "$OUT"
                } > migration-preview.txt
            '''
            recordMigrationPreview(envName)
        }
    }
}
/** 测试 / 备用环境要替换的正式端口：业务仓 compose 写死正式口时用。生产环境或端口相同返回空。 */
def portFrom(Map img, String envName) {
    def prodPort = img.envs?.prod?.publishPort?.toString()
    def mine = img.envs?.get(envName)?.publishPort?.toString()
    return (envName != 'prod' && prodPort && mine && prodPort != mine) ? prodPort : ''
}

/**
 * compose / health.txt 的占位符替换。__IMAGE__、${IMAGE}、:latest 等留给 deploy.sh（回滚要换镜像名）。
 * fromPort 非空：把 ports 里写死的 "<正式口>:<容器口>" 换成本环境 publishPort（同事的新写法常写死正式口）。
 */
@NonCPS
def renderPlaceholders(String text, Map e, Map d, String fromPort = '') {
    if (fromPort) {
        def to = (e.publishPort ?: '').toString()
        def re = java.util.regex.Pattern.compile('(?m)^([ \\t]*-[ \\t]*["\']?)' + java.util.regex.Pattern.quote(fromPort) + '(:[0-9]+)')
        text = re.matcher(text).replaceAll('$1' + java.util.regex.Matcher.quoteReplacement(to) + '$2')
    }
    return text
        .replace('__PUBLISH_PORT__', (e.publishPort ?: '').toString())
        .replace('__HOST_GATEWAY__', (e.hostGateway ?: '').toString())
        .replace('__STACK_DIR__', (e.stackDir ?: '').toString())
        .replace('__STACK__', (e.stackDir ?: '').toString())
        .replace('__ENV_FILE__', (e.envFile ?: '').toString())
        .replace('__VOLUME_ROOT__', (e.volumeRoot ?: '').toString())
        .replace('__CONTAINER_PORT__', (d.containerPort ?: '').toString())
}

/** 一行一项：容器名|running 或 容器名|http|端口|路径|状态码|Host头 */
def healthLines(List services) {
    def out = ''
    for (def s : services) {
        def h = s.health
        if (h.type == 'http') {
            out += "${s.container}|http|${h.port}|${h.path}|${h.ok.join(',')}|${h.host ?: ''}\n"
        } else {
            out += "${s.container}|running\n"
        }
    }
    return out
}

/** 生成 deploy.env：每个值用单引号包起来，值里的单引号转义。不含任何密码。 */
@NonCPS
def envText(Map vars) {
    def sb = new StringBuilder()
    vars.each { k, v ->
        def s = (v ?: '').toString().replace("'", "'\\''")
        sb.append(k).append("='").append(s).append("'\n")
    }
    return sb.toString()
}
