// 标准构建参数。项目 Jenkinsfile 第一行加：
//   properties([parameters(goParams(testBranch: 'test', prodBranch: 'main'))])
// 已经在任务配置里自己管参数的项目（有 ACTION 等额外参数）不要调用本函数。
//
//   BRANCH       发哪个分支：testBranch 只发测试服；prodBranch 发测试服，审批后发正式服
//   BUILD_ONLY   做 CI、打镜像并推仓库，不部署
//   HEAD_SHA     留空则用分支最新提交。webhook 传入这次 push 的提交

def call(Map cfg = [:]) {
    def testBranch = (cfg.testBranch ?: 'test').toString()
    def prodBranch = (cfg.prodBranch ?: 'main').toString()
    return [
        choice(name: 'BRANCH', choices: [testBranch, prodBranch], description: "${testBranch} 只发测试服；${prodBranch} 先发测试服，审批后发正式服"),
        booleanParam(name: 'BUILD_ONLY', defaultValue: false, description: '做 CI、打镜像并推仓库，不部署'),
        string(name: 'HEAD_SHA', defaultValue: '', description: '留空则用分支最新提交'),
        booleanParam(name: 'FORCE_BUILD', defaultValue: false,
            description: '同 commit 也重新构建镜像（基础镜像/仓库层异常后用）'),
    ]
}
