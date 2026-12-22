// DRY_RUN：只检查，不构建、不部署、不审批。
//   - 业务仓 compose 文件在不在
//   - 每个目标机 SSH 能不能连（执行 true）
// 有效配置摘要已由 cdConfig 在流水线开头打印。有问题就 error，让演练变红。

def call(Map img, Map opts = [:]) {
    echo 'DRY_RUN：只检出、合并配置、检查 compose 和 SSH 连通，不构建、不部署、不审批'
    def problems = []
    def cf = (img.envs?.test?.deploy?.composeFile ?: img.envs?.prod?.deploy?.composeFile ?: '').toString()
    if (cf) {
        if (fileExists(cf)) {
            echo "compose 文件存在：${cf}"
        } else {
            problems << "业务仓缺少 compose：${cf}"
        }
    } else {
        echo 'WARN: 未配置 deploy.composeFile'
    }
    def names = (img.envs ?: [:]).keySet().toList()
    echo "检查目标环境：${names}"
    for (def name : names) {
        def e = img.envs[name]
        if (name == 'prod' && img.enableProd == false) {
            continue
        }
        if (!e.host || !e.sshCredential) {
            problems << "${name} 环境缺少 host / sshCredential"
            continue
        }
        withCredentials([sshUserPrivateKey(credentialsId: e.sshCredential, keyFileVariable: 'SSH_KEY', usernameVariable: 'SSH_CRED_USER')]) {
            withEnv(["DRY_HOST=${e.host}", "DRY_PORT=${e.sshPort}", "DRY_USER=${e.sshUser}"]) {
                def rc = sh(returnStatus: true, script: '''ssh -i "$SSH_KEY" -p "$DRY_PORT" -o StrictHostKeyChecking=accept-new -o IdentitiesOnly=yes -o BatchMode=yes -o ConnectTimeout=15 "$DRY_USER@$DRY_HOST" true''')
                if (rc == 0) {
                    echo "SSH 连通：${name} ${e.sshUser}@${e.host}:${e.sshPort}"
                } else {
                    problems << "${name} SSH 连不上：${e.sshUser}@${e.host}:${e.sshPort}（rc=${rc}）"
                }
            }
        }
    }
    if (problems) {
        error("DRY_RUN 发现问题：\n- " + problems.join('\n- '))
    }
    echo 'DRY_RUN OK'
}
