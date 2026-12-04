// 在 worker 上、部署之前生成接口文档。
// 有变化就用 github-actions[bot] 提交并推回 pushBranch，再按参数导入 Apifox。
// 部署机上没有源码，不在那里做这件事。
//
// apiDocs:
//   cmd              在编译镜像里执行的命令，例如 swag init -g cmd/server/main.go -o docs/api
//   dir              要提交的目录，默认 docs/api
//   commitMessage    默认 chore: update swagger docs（须含 update swagger，流水线才跳过这次提交）
//   pushBranch       默认 test
//   spec             OpenAPI 文件，默认 <dir>/swagger.json
//   apifoxProject    Apifox 项目号。空则不导入
//   apifoxBranch     Apifox 分支号，可空
//   apifoxCredential 默认 apifox-token

def call(Map cfg = [:]) {
    def docs = cfg.apiDocs
    if (!(docs instanceof Map)) {
        return
    }
    def cmd = (docs.cmd ?: '').toString().trim()
    if (!cmd) {
        return
    }
    def image = (cfg.image ?: '').toString().trim()
    if (!image) {
        error('apiDocs 需要参数 image（编译镜像）')
    }
    def dir = (docs.dir ?: 'docs/api').toString()
    def message = (docs.commitMessage ?: 'chore: update swagger docs').toString()
    def branch = (docs.pushBranch ?: 'test').toString()
    def spec = (docs.spec ?: "${dir}/swagger.json").toString()
    def projectId = (docs.apifoxProject ?: '').toString().trim()
    def branchId = (docs.apifoxBranch ?: '').toString().trim()
    def apifoxCredential = (docs.apifoxCredential ?: 'apifox-token').toString()

    withEnv([
        "GO_IMAGE=${image}",
        "API_CMD=${cmd}",
        "DOCS_DIR=${dir}",
        "COMMIT_MSG=${message}",
    ]) {
        sh '''
            set -euo pipefail
            docker run --rm --network=host \
              -e GOPROXY="${GOPROXY:-https://goproxy.cn,direct}" \
              -v "$PWD":/src -w /src "$GO_IMAGE" \
              sh -c "$API_CMD"
            git add -- "$DOCS_DIR"
            if git diff --staged --quiet; then
              echo "api docs unchanged"
              rm -f .go-api-docs.push
            else
              git -c user.name="github-actions[bot]" -c user.email="github-actions[bot]@users.noreply.github.com" \
                commit -m "$COMMIT_MSG"
              echo push > .go-api-docs.push
            fi
        '''
    }
    if (fileExists('.go-api-docs.push')) {
        pushDocs(cfg, branch)
    }
    if (projectId && fileExists(spec)) {
        importApifox(apifoxCredential, projectId, branchId, spec)
    }
}

def pushDocs(Map cfg, String branch) {
    def id = (cfg.credentialsId ?: 'github-token').toString()
    def pushed = false
    try {
        withCredentials([sshUserPrivateKey(credentialsId: id, keyFileVariable: 'GIT_KEY')]) {
            withEnv(["PUSH_BRANCH=${branch}"]) {
                sh '''
                    set -euo pipefail
                    GIT_SSH_COMMAND="ssh -i $GIT_KEY -o IdentitiesOnly=yes -o StrictHostKeyChecking=accept-new" \
                      git push origin "HEAD:${PUSH_BRANCH}"
                '''
            }
        }
        pushed = true
    } catch (Throwable t) {
        def msg = (t.message ?: '').toString()
        if (!msg.contains('where')) {
            throw t
        }
        echo "apiDocs：凭据 ${id} 不是 SSH 私钥，改用账号密码推送"
    }
    if (pushed) {
        return
    }
    withCredentials([usernamePassword(credentialsId: id, usernameVariable: 'GH_USER', passwordVariable: 'GH_TOKEN')]) {
        withEnv(["PUSH_BRANCH=${branch}"]) {
            sh '''
                set +x
                set -euo pipefail
                url=$(git remote get-url origin)
                case "$url" in
                  git@github.com:*) url="https://github.com/${url#git@github.com:}" ;;
                esac
                url="${url%.git}"
                git -c "http.extraheader=AUTHORIZATION: basic $(printf '%s:%s' "$GH_USER" "$GH_TOKEN" | base64 | tr -d '\\n')" \
                  push "${url}.git" "HEAD:${PUSH_BRANCH}"
            '''
        }
    }
}

def importApifox(String credentialId, String projectId, String branchId, String spec) {
    withCredentials([string(credentialsId: credentialId, variable: 'APIFOX_TOKEN')]) {
        withEnv(["APIFOX_PROJECT=${projectId}", "APIFOX_BRANCH=${branchId}", "APIFOX_SPEC=${spec}"]) {
            sh '''
                set +x
                set -euo pipefail
                python3 - "$APIFOX_SPEC" "$APIFOX_PROJECT" "$APIFOX_BRANCH" <<'PY'
import json, os, sys, urllib.request
spec_path, project, branch = sys.argv[1], sys.argv[2], sys.argv[3]
spec = json.loads(open(spec_path, encoding="utf-8").read())
options = {
    "endpointOverwriteBehavior": "OVERWRITE_EXISTING",
    "schemaOverwriteBehavior": "OVERWRITE_EXISTING",
    "updateFolderOfChangedEndpoint": True,
    "prependBasePath": False,
}
if branch:
    options["targetBranchId"] = int(branch)
payload = {"input": json.dumps(spec, ensure_ascii=False), "options": options}
req = urllib.request.Request(
    "https://api.apifox.com/v1/projects/%s/import-openapi?locale=zh-CN" % project,
    data=json.dumps(payload).encode("utf-8"),
    headers={
        "X-Apifox-Api-Version": "2024-03-28",
        "Authorization": "Bearer " + os.environ["APIFOX_TOKEN"],
        "Content-Type": "application/json",
        "Accept": "application/json",
    },
    method="POST",
)
with urllib.request.urlopen(req, timeout=120) as resp:
    body = json.loads(resp.read().decode("utf-8"))
counters = (body.get("data") or {}).get("counters") or {}
errors = (body.get("data") or {}).get("errors") or []
print("apifox created", counters.get("endpointCreated", 0),
      "updated", counters.get("endpointUpdated", 0),
      "failed", counters.get("endpointFailed", 0),
      "errors", len(errors))
if int(counters.get("endpointFailed") or 0) > 0 or len(errors) > 0:
    raise SystemExit("Apifox import failed")
PY
            '''
        }
    }
}
