// 标准构建参数。项目 Jenkinsfile 第一行加：
//   properties([parameters(goParams(testBranch: 'test', prodBranch: 'main'))])
//
// 日常入口：任务侧栏「发布」页（选环境 → 选分支 → 点发布）。
// 本参数给流水线读，也可给运维走「带参数构建」：
//   ENV          test=测试服；prod=正式服（正式仍先测后正，须填写发布说明并经管理员审批）
//   BRANCH       测服：任意非主分支；正式：必须是 prodBranch（页面会锁死）
//   RELEASE_NOTE 正式服必填：功能变更、修复内容、影响范围及必要风险（不得为空或纯空白）
//   FORCE_BUILD  运维后门：同 commit 也重打镜像（日常发布页不展示）

def call(Map cfg = [:]) {
    def testBranch = (cfg.testBranch ?: 'test').toString()
    def prodBranch = (cfg.prodBranch ?: 'main').toString()
    return [
        choice(
            name: 'ENV',
            choices: ['test', 'prod'],
            description: "测试服 / 正式服。正式服分支固定为 ${prodBranch}，且仍先部署测试服再人工审批正式服"
        ),
        string(
            name: 'BRANCH',
            defaultValue: testBranch,
            description: "测服可选任意非 ${prodBranch} 的分支；正式服请填 ${prodBranch}（发布页会锁死）"
        ),
        text(
            name: 'RELEASE_NOTE',
            defaultValue: '',
            description: '【正式发布必填】本次发布的功能变更、修复内容、影响范围及风险说明（不得为空或仅空白字符；测试服无需填写）'
        ),
        booleanParam(
            name: 'FORCE_BUILD',
            defaultValue: false,
            description: '【运维】同 commit 也重新构建镜像（基础镜像/仓库层异常后用；日常发布页不展示）'
        ),
    ]
}
