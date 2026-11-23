// 可嵌入现有流水线的 Go 验证：检出（可选）+ migrations（可选）+ goTest。
// 给带审批/部署的任务用；只要「检出+测试」的新任务请直接用 goPipeline。

def call(Map cfg = [:]) {
    def doCheckout = cfg.checkout != false
    def checkMigrations = cfg.checkMigrations == true || cfg.checkMigrations?.toString() == 'true'
    def doTest = cfg.test != false

    if (doCheckout) {
        goCheckout(cfg)
    }
    if (checkMigrations) {
        sh '''
            set -euo pipefail
            if [ -n "${CHANGE_ID:-}" ] || { [ -n "${BASE_SHA:-}" ] && [ -n "${HEAD_SHA:-}" ]; }; then
              echo "== 校验 migrations =="
              if [ -n "${CHANGE_ID:-}" ]; then
                git fetch --no-tags --depth=1 origin "${CHANGE_TARGET}"
                MIG_BASE=$(git rev-parse "origin/${CHANGE_TARGET}")
                MIG_HEAD="${GIT_COMMIT:-${HEAD_SHA:-}}"
              else
                MIG_BASE="$BASE_SHA"
                MIG_HEAD="$HEAD_SHA"
              fi
              echo "base=$MIG_BASE head=$MIG_HEAD"
              bash .github/scripts/validate-new-migrations.sh "$MIG_BASE" "$MIG_HEAD"
            else
              echo "== 跳过 migrations 校验 =="
            fi
        '''
    }
    if (doTest) {
        goTest(cfg)
    }
}
