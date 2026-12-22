// Python 发布任务的标准参数。项目 Jenkinsfile 第一行写：
//   properties([parameters(pythonParams(testBranch: 'test', prodBranch: 'master'))])
//
// 在 goParams（ENV / BRANCH / RELEASE_NOTE / FORCE_BUILD）基础上加：
//   BACKUP_ONLY  只发备用服，不动测试服和正式服

def call(Map cfg = [:]) {
    def base = goParams(cfg)
    base << booleanParam(name: 'BACKUP_ONLY', defaultValue: false,
        description: '只发备用服（Mac mini），不动测试服和正式服')
    return base
}
