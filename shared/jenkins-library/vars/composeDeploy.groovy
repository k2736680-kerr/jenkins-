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
    def cmd = c.composeCmd ? c.composeCmd.toString() : '$DC'
    def full = "${cmd}${c.envFile == true ? ' --env-file .env' : ''} -f ${q(composeFile)}".toString()
    def lines = ['set -euo pipefail', "cd ${q(c.stackDir)}"]
    lines << 'if docker compose version >/dev/null 2>&1; then DC="docker compose"; elif command -v docker-compose >/dev/null 2>&1; then DC="docker-compose"; else echo "需要 docker compose 插件或 docker-compose" >&2; exit 1; fi'
    if (c.envFile == true) {
        lines << 'test -f .env && chmod 600 .env'
    }
    if (c.remotePre) {
        lines << c.remotePre.toString()
    }
    assigns.each { lines << "export ${it}".toString() }
    lines << "${full} config >/dev/null".toString()
    lines << "${full} pull ${(c.pullServices ?: []).join(' ')}".toString()
    lines << "${full} up -d".toString()
    lines << "${full} ps".toString()
    writeFile file: '.compose-remote.sh', text: lines.join('\n') + '\n'

    withCredentials([
        sshUserPrivateKey(credentialsId: c.sshCredential.toString(), keyFileVariable: 'SSH_KEY', usernameVariable: 'SSH_CRED_USER'),
        usernamePassword(credentialsId: c.registryCredential.toString(), usernameVariable: 'REGISTRY_USER', passwordVariable: 'REGISTRY_PASSWORD'),
    ]) {
        def uploads = [[composeFile, composeFile]] + ((c.extraFiles ?: []).collect { [it[0].toString(), (it.size() > 1 ? it[1] : it[0]).toString()] })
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
ssh $SSH_OPTS "$T" bash -s < .compose-remote.sh
'''
        }
    }
}

@NonCPS
def q(Object v) {
    return "'" + (v ?: '').toString().replace("'", "'\\''") + "'"
}
