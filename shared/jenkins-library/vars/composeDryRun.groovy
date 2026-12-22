// composeStackPipeline 的 DRY_RUN：检查 compose 文件和目标机 SSH 连通，不构建、不部署、不审批。
def call(Map c) {
    def problems = []
    if (!fileExists(c.composeFile.toString())) {
        problems << "缺少 compose 文件：${c.composeFile}"
    } else {
        echo "compose 文件存在：${c.composeFile}"
    }
    if (!c.host || !c.sshCredential) {
        problems << '缺少 host / sshCredential'
    } else {
        withCredentials([sshUserPrivateKey(credentialsId: c.sshCredential.toString(), keyFileVariable: 'SSH_KEY', usernameVariable: 'SSH_CRED_USER')]) {
            withEnv(["DRY_HOST=${c.host}", "DRY_PORT=${c.sshPort ?: '22'}", "DRY_USER=${c.sshUser ?: 'hadoop'}", "DRY_DIR=${c.stackDir}"]) {
                def rc = sh(returnStatus: true, script: '''ssh -i "$SSH_KEY" -p "$DRY_PORT" -o StrictHostKeyChecking=accept-new -o IdentitiesOnly=yes -o BatchMode=yes -o ConnectTimeout=15 "$DRY_USER@$DRY_HOST" "test -d '$DRY_DIR'"''')
                if (rc == 0) {
                    echo "SSH 连通，目录存在：${c.sshUser ?: 'hadoop'}@${c.host}:${c.stackDir}"
                } else {
                    problems << "SSH 连不上或目录不存在：${c.host}:${c.stackDir}（rc=${rc}）"
                }
            }
        }
    }
    if (problems) {
        error("DRY_RUN 发现问题：\n- " + problems.join('\n- '))
    }
    echo 'DRY_RUN OK'
}
