// composeStackPipeline 的部署步骤：上传 compose → 目标机登录仓库 → config / pull / up -d / ps。
// 只在目标机执行 compose，不在目标机构建镜像。

def call(Map c) {
    def images = (c.images instanceof List) ? c.images : []
    def composeFile = c.composeFile.toString()
    // 占位符版 compose：本地先替换成镜像名
    def subst = images.findAll { it.placeholder }
    if (subst) {
        def text = readFile(composeFile)
        subst.each { im ->
            text = text.replace(im.placeholder.toString(), env["IMG_${im.var}"].toString())
        }
        writeFile file: composeFile, text: text
    }
    def assigns = images.findAll { !it.placeholder }.collect { im -> "${im.var}=${q(env["IMG_${im.var}"])}".toString() }
    // 默认：有 docker compose 插件用插件，否则用 docker-compose（214 等老机器）
    def envFlag = c.envFile == true ? ' --env-file .env' : ''
    def customCmd = c.composeCmd ? c.composeCmd.toString() : ''
    def explicitOverride = (c.overrideFile ?: '').toString().trim()
    def secretEnv = cdSecretEnv.normalize(c.secretEnv)

    def lines = ['set -euo pipefail', "cd ${q(c.stackDir)}"]
    lines << 'if docker compose version >/dev/null 2>&1; then DC="docker compose"; elif command -v docker-compose >/dev/null 2>&1; then DC="docker-compose"; else echo "需要 docker compose 插件或 docker-compose" >&2; exit 1; fi'
    if (c.envFile == true) {
        lines << 'test -f .env && chmod 600 .env'
    }
    assigns.each { lines << "export ${it}".toString() }
    if (customCmd) {
        lines << "FULL=${q(customCmd + envFlag + ' -f ' + composeFile)}"
        lines << "echo \"[compose] custom cmd: ${customCmd} (compose=${composeFile})\""
        lines << '${FULL} config >/dev/null'
        lines << "\${FULL} pull ${(c.pullServices ?: []).join(' ')}".toString()
        lines << '${FULL} up -d'
        lines << '${FULL} ps'
    } else {
        lines << "COMPOSE_FILE=${q(composeFile)}"
        lines << "EXPLICIT_OVERRIDE=${q(explicitOverride)}"
        lines << 'OVERRIDE_FILE=""'
        lines << 'if [ -n "$EXPLICIT_OVERRIDE" ]; then'
        lines << '  if [ -f "$EXPLICIT_OVERRIDE" ]; then'
        lines << '    OVERRIDE_FILE="$EXPLICIT_OVERRIDE"'
        lines << '  else'
        lines << '    echo "[compose][WARN] overrideFile not found: $EXPLICIT_OVERRIDE"'
        lines << '  fi'
        lines << 'else'
        lines << '  COMPOSE_DIR="$(dirname "$COMPOSE_FILE")"'
        lines << '  for cand in "$COMPOSE_DIR/docker-compose.override.yaml" "$COMPOSE_DIR/docker-compose.override.yml" "$COMPOSE_DIR/compose.override.yaml" "$COMPOSE_DIR/compose.override.yml" docker-compose.override.yaml docker-compose.override.yml compose.override.yaml compose.override.yml; do'
        lines << '    if [ -f "$cand" ] && [ "$cand" != "$COMPOSE_FILE" ]; then'
        lines << '      OVERRIDE_FILE="$cand"'
        lines << '      break'
        lines << '    fi'
        lines << '  done'
        lines << 'fi'
        lines << 'if [ -n "$OVERRIDE_FILE" ]; then'
        lines << '  echo "[compose] override detected: $OVERRIDE_FILE (merging with $COMPOSE_FILE)"'
        lines << "  \$DC${envFlag} -f \"\$COMPOSE_FILE\" -f \"\$OVERRIDE_FILE\" config >/dev/null"
        lines << "  \$DC${envFlag} -f \"\$COMPOSE_FILE\" -f \"\$OVERRIDE_FILE\" pull ${(c.pullServices ?: []).join(' ')}".toString()
        lines << "  \$DC${envFlag} -f \"\$COMPOSE_FILE\" -f \"\$OVERRIDE_FILE\" up -d"
        lines << "  \$DC${envFlag} -f \"\$COMPOSE_FILE\" -f \"\$OVERRIDE_FILE\" ps"
        lines << 'else'
        lines << '  echo "[compose] no override file found, using $COMPOSE_FILE"'
        lines << "  \$DC${envFlag} -f \"\$COMPOSE_FILE\" config >/dev/null"
        lines << "  \$DC${envFlag} -f \"\$COMPOSE_FILE\" pull ${(c.pullServices ?: []).join(' ')}".toString()
        lines << "  \$DC${envFlag} -f \"\$COMPOSE_FILE\" up -d"
        lines << "  \$DC${envFlag} -f \"\$COMPOSE_FILE\" ps"
        lines << 'fi'
    }
    writeFile file: '.compose-remote.sh', text: lines.join('\n') + '\n'

    def uploads = [[composeFile, composeFile]] + ((c.extraFiles ?: []).collect { [it[0].toString(), (it.size() > 1 ? it[1] : it[0]).toString()] })
    withCredentials([
        sshUserPrivateKey(credentialsId: c.sshCredential.toString(), keyFileVariable: 'SSH_KEY', usernameVariable: 'SSH_CRED_USER'),
        usernamePassword(credentialsId: c.registryCredential.toString(), usernameVariable: 'REGISTRY_USER', passwordVariable: 'REGISTRY_PASSWORD'),
    ]) {
        withEnv(["DEPLOY_HOST=${c.host}", "DEPLOY_PORT=${c.sshPort ?: '22'}", "DEPLOY_USER=${c.sshUser ?: 'hadoop'}",
                 "STACK_DIR=${c.stackDir}", "REGISTRY_HOST=${c.registryHost}",
                 "UPLOADS=${uploads.collect { it[0] + ':' + it[1] }.join(' ')}"]) {
            sh '''#!/bin/bash
set -euo pipefail
SSH_OPTS="-i $SSH_KEY -p $DEPLOY_PORT -o StrictHostKeyChecking=accept-new -o IdentitiesOnly=yes -o BatchMode=yes -o ConnectTimeout=30"
SCP_OPTS="-i $SSH_KEY -P $DEPLOY_PORT -o StrictHostKeyChecking=accept-new -o IdentitiesOnly=yes -o BatchMode=yes -o ConnectTimeout=30"
T="$DEPLOY_USER@$DEPLOY_HOST"
for pair in $UPLOADS; do
  src="${pair%%:*}"; dst="${pair##*:}"
  ssh $SSH_OPTS "$T" "mkdir -p '$STACK_DIR/$(dirname "$dst")'"
  scp $SCP_OPTS "$src" "$T:$STACK_DIR/$dst"
done
printf '%s' "$REGISTRY_PASSWORD" | ssh $SSH_OPTS "$T" "docker login $REGISTRY_HOST --username '$REGISTRY_USER' --password-stdin >/dev/null"
'''
        }
    }

    // 若有 remotePre（如 magpie 刷新模板 .env），先执行它，再注入 secretEnv，避免模板覆盖密钥
    if (c.remotePre) {
        def preLines = ['set -euo pipefail', "cd ${q(c.stackDir)}"]
        if (c.envFile == true) {
            preLines << 'test -f .env && chmod 600 .env'
        }
        preLines << c.remotePre.toString()
        writeFile file: '.compose-remote-pre.sh', text: preLines.join('\n') + '\n'
        withCredentials([
            sshUserPrivateKey(credentialsId: c.sshCredential.toString(), keyFileVariable: 'SSH_KEY', usernameVariable: 'SSH_CRED_USER'),
        ]) {
            withEnv(["DEPLOY_HOST=${c.host}", "DEPLOY_PORT=${c.sshPort ?: '22'}", "DEPLOY_USER=${c.sshUser ?: 'hadoop'}"]) {
                sh '''#!/bin/bash
set -euo pipefail
SSH_OPTS="-i $SSH_KEY -p $DEPLOY_PORT -o StrictHostKeyChecking=accept-new -o IdentitiesOnly=yes -o BatchMode=yes -o ConnectTimeout=30"
ssh $SSH_OPTS "$DEPLOY_USER@$DEPLOY_HOST" bash -s < .compose-remote-pre.sh
'''
            }
        }
    }

    if (!secretEnv.isEmpty()) {
        def targetEnvFile = (c.secretEnvFile ?: "${c.stackDir}/.env").toString().trim()
        cdSecretEnv.inject(
            secretEnv    : secretEnv,
            envFile      : targetEnvFile,
            host         : c.host,
            sshPort      : c.sshPort ?: '22',
            sshUser      : c.sshUser ?: 'hadoop',
            sshCredential: c.sshCredential,
            backupDir    : "${c.stackDir}/.archive/config",
        )
    }
    if (c.secretYaml instanceof Map && !c.secretYaml.isEmpty()) {
        cdSecretEnv.injectYaml(
            secretYaml   : c.secretYaml,
            stackDir     : c.stackDir,
            host         : c.host,
            sshPort      : c.sshPort ?: '22',
            sshUser      : c.sshUser ?: 'hadoop',
            sshCredential: c.sshCredential,
            backupDir    : "${c.stackDir}/.archive/config",
        )
    }

    withCredentials([
        sshUserPrivateKey(credentialsId: c.sshCredential.toString(), keyFileVariable: 'SSH_KEY', usernameVariable: 'SSH_CRED_USER'),
    ]) {
        withEnv(["DEPLOY_HOST=${c.host}", "DEPLOY_PORT=${c.sshPort ?: '22'}", "DEPLOY_USER=${c.sshUser ?: 'hadoop'}"]) {
            sh '''#!/bin/bash
set -euo pipefail
SSH_OPTS="-i $SSH_KEY -p $DEPLOY_PORT -o StrictHostKeyChecking=accept-new -o IdentitiesOnly=yes -o BatchMode=yes -o ConnectTimeout=30"
ssh $SSH_OPTS "$DEPLOY_USER@$DEPLOY_HOST" bash -s < .compose-remote.sh
'''
        }
    }
}

@NonCPS
def q(Object v) {
    return "'" + (v ?: '').toString().replace("'", "'\\''") + "'"
}
