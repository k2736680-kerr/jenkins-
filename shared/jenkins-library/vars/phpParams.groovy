// PHP 发布任务的标准参数。项目 Jenkinsfile 第一行写：
//   properties([parameters(phpParams(testBranch: 'test', prodBranch: 'main'))])
//
// 在 goParams（BRANCH / BUILD_ONLY / HEAD_SHA）基础上加两个 PHP 侧开关：
//   FORCE_BUILD  同 commit 也重新构建镜像（基础镜像更新、需要重打时用）
//   BACKUP_ONLY  只发备用服，不动测试服和正式服

def call(Map cfg = [:]) {
    def base = goParams(cfg)
    base << booleanParam(name: 'FORCE_BUILD', defaultValue: false,
        description: '同 commit 也重新构建镜像（基础镜像更新后用）')
    base << booleanParam(name: 'BACKUP_ONLY', defaultValue: false,
        description: '只发备用服（Mac mini），不动测试服和正式服')
    return base
}
