// PHP 发布任务的标准参数。项目 Jenkinsfile 第一行写：
//   properties([parameters(phpParams(testBranch: 'test', prodBranch: 'main'))])
//
// 与 goParams 同一套：ENV / BRANCH / FORCE_BUILD（运维后门）。
// 日常用侧栏「发布」页；不再单独挂 BUILD_ONLY / BACKUP_ONLY / 重复的 FORCE_BUILD。

def call(Map cfg = [:]) {
    return goParams(cfg)
}
