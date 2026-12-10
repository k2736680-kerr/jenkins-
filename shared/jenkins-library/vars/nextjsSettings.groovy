// 汇总 Next.js CI 配置。调用参数优先，其次环境变量。
// CI 镜像：显式 image > 环境变量 NODE_IMAGE > 业务仓 Dockerfile 的 ARG NODE_IMAGE（检出后由 nextjsCdPipeline 补齐）。
// 默认 testCmd：npm ci && npm run --if-present db:generate && npm run lint && npm run --if-present test:unit
// 注意：dockerTest 用 POSIX sh 跑脚本，不要写 bash 专有的 pipefail。

def call(Map cfg = [:]) {
    def image = firstText(cfg.image, env.NODE_IMAGE, '')
    def testCmd = firstText(cfg.testCmd, env.TEST_CMD, defaultNextjsCiCmd())
    def extra = com.company.JenkinsUtils.mergeEnv(cfg.env instanceof Map ? cfg.env : null)
    return [image: image, testCmd: testCmd, env: extra]
}

def defaultNextjsCiCmd() {
    return '''
set -eu
echo "== CI npm ci =="
npm config set registry https://registry.npmmirror.com
echo "npm registry=$(npm config get registry)"
npm ci
echo "== CI db:generate (if present) =="
npm run --if-present db:generate
echo "== CI lint =="
npm run lint
echo "== CI test:unit (if present) =="
npm run --if-present test:unit
'''
}

def firstText(Object... items) {
    for (def item : items) {
        def text = item?.toString()?.trim()
        if (text && text != 'null') {
            return text
        }
    }
    return ''
}
