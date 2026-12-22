// Flutter 移动端构建参数。项目 Jenkinsfile 第一行加：
//   properties([parameters(flutterParams(testBranch: 'test', prodBranch: 'master'))])
//
// 日常入口：任务侧栏「发布」页（选环境 → 选分支 → 点发布）。
//   ENV          test=测试构建/内测轨；prod=正式发布（锁 prodBranch，先构建再人工审批发布）
//   BRANCH       test 可选任意非主分支；prod 锁死 prodBranch
//   RELEASE_NOTE 正式发布必填：功能变更、修复内容、影响范围及必要风险（不得为空或纯空白）
//   FORCE_BUILD  运维后门：忽略缓存重新构建（日常发布页不展示）

def call(Map cfg = [:]) {
    def testBranch = (cfg.testBranch ?: 'test').toString()
    def prodBranch = (cfg.prodBranch ?: 'master').toString()
    return [
        choice(
            name: 'ENV',
            choices: ['test', 'prod'],
            description: "测试构建 / 正式发布。正式发布分支固定为 ${prodBranch}，先构建验证再人工审批发布"
        ),
        string(
            name: 'BRANCH',
            defaultValue: testBranch,
            description: "测试构建可选任意非 ${prodBranch} 的分支；正式发布请填 ${prodBranch}（发布页会锁死）"
        ),
        text(
            name: 'RELEASE_NOTE',
            defaultValue: '',
            description: '【正式发布必填】本次发布的功能变更、修复内容、影响范围及风险说明（不得为空或仅空白字符；测试构建无需填写）'
        ),
        booleanParam(
            name: 'FORCE_BUILD',
            defaultValue: false,
            description: '【运维】强制忽略缓存重新构建（日常发布页不展示）'
        ),
    ]
}
