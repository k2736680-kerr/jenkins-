// 统一发布参数（流水线自己生成，项目 Jenkinsfile 不再写 properties）。
//
//   发布页只给用户 3 项：ENV / BRANCH / RELEASE_NOTE。
//   运维高级选项 FORCE_BUILD / BACKUP_ONLY / DRY_RUN 也在这里，由插件的发布页折叠显示（只对 admin / 项目管理员）。
//
//   ENV           test=测试环境 / prod=生产环境
//   BRANCH        测试环境：除 prodBranch 外任意分支；生产环境：锁定 prodBranch
//   RELEASE_NOTE  生产环境必填（去掉空白后非空）
//   FORCE_BUILD   同 commit 也重新构建镜像
//   BACKUP_ONLY   只发备用服，不动测试和生产
//   DRY_RUN       只做检出、合并配置、渲染 compose、测 SSH 连通，不构建、不部署、不审批
//
// 用法：cdParams(stack: 'go', testBranch: 'test', prodBranch: 'master')；prodBranch 缺省取栈默认值。

def call(Map cfg = [:]) {
    def stack = (cfg.stack ?: 'go').toString()
    def testBranch = (cfg.testBranch ?: 'test').toString()
    def prodBranch = (cfg.prodBranch ?: cdDefaultProdBranch(stack)).toString()
    def params = [
        choice(
            name: 'ENV',
            choices: ['test', 'prod'],
            description: (stack == 'flutter')
                ? "test=测试环境（测试轨 / 内测）；prod=生产环境。生产环境分支固定为 ${prodBranch}，先构建验证、再经管理员发布审批后上架"
                : "test=测试环境，prod=生产环境。生产环境分支固定为 ${prodBranch}，且仍先部署测试环境、再经管理员发布审批"
        ),
        string(
            name: 'BRANCH',
            defaultValue: testBranch,
            description: "测试环境可选任意非 ${prodBranch} 的分支；生产环境请填 ${prodBranch}（发布页会锁定）"
        ),
        text(
            name: 'RELEASE_NOTE',
            defaultValue: '',
            description: '【生产环境必填】本次发布的功能变更、修复内容、影响范围及风险说明（不得为空或仅空白字符；测试环境无需填写）'
        ),
        booleanParam(
            name: 'FORCE_BUILD',
            defaultValue: false,
            description: '【运维】同 commit 也重新构建镜像（基础镜像或仓库层异常后用）'
        ),
    ]
    if (cfg.backup != false) {
        params << booleanParam(
            name: 'BACKUP_ONLY',
            defaultValue: false,
            description: '【运维】只发备用服，不动测试和生产'
        )
    }
    params << booleanParam(
        name: 'DRY_RUN',
        defaultValue: false,
        description: '【运维】演练：只检出、合并配置、渲染 compose、测 SSH 连通，不构建、不部署、不审批'
    )
    return params
}
