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
            def hasSec = (c.secretEnv instanceof Map && !c.secretEnv.isEmpty()) || (c.secretYaml instanceof Map && !c.secretYaml.isEmpty())
            withEnv(["DRY_HOST=${c.host}", "DRY_PORT=${c.sshPort ?: '22'}", "DRY_USER=${c.sshUser ?: 'hadoop'}",
                     "DRY_DIR=${c.stackDir}", "DRY_COMPOSE=${c.composeFile}", "DRY_OVERRIDE=${c.overrideFile ?: '-'}",
                     "DRY_NEED_PY=${hasSec ? '1' : '0'}"]) {
                def out = sh(returnStdout: true, script: '''
                  set +e
                  ssh -i "$SSH_KEY" -p "$DRY_PORT" -o StrictHostKeyChecking=accept-new -o IdentitiesOnly=yes -o BatchMode=yes -o ConnectTimeout=15 "$DRY_USER@$DRY_HOST" bash -s -- "$DRY_DIR" "$DRY_COMPOSE" "$DRY_OVERRIDE" "$DRY_NEED_PY" <<'REMOTE'
set -e
dir="$1"; comp="$2"; explicit="$3"; need_py="$4"
[ "$explicit" = "-" ] && explicit=""
test -d "$dir"
cd "$dir"
ovr=none
if [ -n "$explicit" ]; then
  if [ -f "$explicit" ]; then ovr="$explicit"; else ovr="missing:$explicit"; fi
else
  cdir=$(dirname "$comp")
  for cand in "$cdir/docker-compose.override.yaml" "$cdir/docker-compose.override.yml" "$cdir/compose.override.yaml" "$cdir/compose.override.yml" docker-compose.override.yaml docker-compose.override.yml compose.override.yaml compose.override.yml; do
    if [ -f "$cand" ] && [ "$cand" != "$comp" ]; then ovr="$cand"; break; fi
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
                    echo "SSH 连通，目录存在：${c.sshUser ?: 'hadoop'}@${c.host}:${c.stackDir}（${out}）"
                    if (out.contains('python3=MISSING')) {
                        problems << "目标机缺少 python3（secretEnv 注入需要 python3）"
                    }
                } else {
                    problems << "SSH 连不上或目录不存在：${c.host}:${c.stackDir}（${out}）"
                }
            }
        }
    }
    if (c.secretEnv instanceof Map && !c.secretEnv.isEmpty()) {
        echo "secretEnv 已声明：${c.secretEnv.keySet().toList().sort().join(', ')}"
    }
    if (c.secretYaml instanceof Map && !c.secretYaml.isEmpty()) {
        def yk = (c.secretYaml.keys instanceof Map) ? c.secretYaml.keys : c.secretYaml
        echo "secretYaml 已声明（${c.secretYaml.file ?: 'config.yaml'}）：${yk.keySet().toList().sort().join(', ')}"
    }
    if (problems) {
        error("DRY_RUN 发现问题：\n- " + problems.join('\n- '))
    }
    echo 'DRY_RUN OK'
}
