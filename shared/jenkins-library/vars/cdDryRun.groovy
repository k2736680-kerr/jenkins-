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
            def hasSec = (e.secretEnv instanceof Map && !e.secretEnv.isEmpty()) || (e.secretYaml instanceof Map && !e.secretYaml.isEmpty())
            withEnv(["DRY_HOST=${e.host}", "DRY_PORT=${e.sshPort}", "DRY_USER=${e.sshUser}",
                     "DRY_DIR=${e.stackDir ?: '-'}", "DRY_NEED_PY=${hasSec ? '1' : '0'}"]) {
                def out = sh(returnStdout: true, script: '''
                  set +e
                  ssh -i "$SSH_KEY" -p "$DRY_PORT" -o StrictHostKeyChecking=accept-new -o IdentitiesOnly=yes -o BatchMode=yes -o ConnectTimeout=15 "$DRY_USER@$DRY_HOST" bash -s -- "$DRY_DIR" "$DRY_NEED_PY" <<'REMOTE'
ovr=none
dir="$1"; need_py="$2"
[ "$dir" = "-" ] && dir=""
if [ -n "$dir" ] && [ -d "$dir" ]; then
  for cand in docker-compose.override.yaml docker-compose.override.yml compose.override.yaml compose.override.yml; do
    if [ -f "$dir/$cand" ]; then ovr="$cand"; break; fi
  done
fi
py=skip
if [ "$need_py" = "1" ]; then
  if command -v python3 >/dev/null 2>&1; then py=$(python3 --version 2>&1 | tr ' ' _); else py=MISSING; fi
fi
echo "SSH_OK override=$ovr python3=$py"
REMOTE
                  rc=$?
                  [ "$rc" -eq 0 ] || echo "SSH_FAIL rc=$rc"
                ''').trim()
                if (out.contains('SSH_OK')) {
                    echo "SSH 连通：${name} ${e.sshUser}@${e.host}:${e.sshPort}（${out}）"
                    if (out.contains('python3=MISSING')) {
                        problems << "${name} 目标机缺少 python3（secretEnv/secretYaml 注入需要 python3）"
                    }
                } else {
                    problems << "${name} SSH 连不上：${e.sshUser}@${e.host}:${e.sshPort}（${out}）"
                }
            }
        }
        if (e.secretEnv instanceof Map && !e.secretEnv.isEmpty()) {
            echo "secretEnv（${name}）已声明：${e.secretEnv.keySet().toList().sort().join(', ')}"
        }
        if (e.secretYaml instanceof Map && !e.secretYaml.isEmpty()) {
            def yk = (e.secretYaml.keys instanceof Map) ? e.secretYaml.keys : e.secretYaml
            echo "secretYaml（${name}）已声明（${e.secretYaml.file ?: 'config.yaml'}）：${yk.keySet().toList().sort().join(', ')}"
        }
    }
    if (problems) {
        error("DRY_RUN 发现问题：\n- " + problems.join('\n- '))
    }
    echo 'DRY_RUN OK'
}
