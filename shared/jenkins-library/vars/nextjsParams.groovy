// Next.js 发布任务的标准参数。项目 Jenkinsfile 第一行写：
//   properties([parameters(nextjsParams(testBranch: 'test', prodBranch: 'main'))])
//
// 与 goParams 同一套：ENV / BRANCH / FORCE_BUILD（运维后门）。

def call(Map cfg = [:]) {
    return goParams(cfg)
}
