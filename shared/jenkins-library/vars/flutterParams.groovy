// Flutter 发布参数：和 Go / PHP / Python / Next 完全相同，统一由 cdParams 生成。
//   项目 Jenkinsfile 第一行（不要自己写 properties）：
//     if (cdParamsGuard { properties([parameters(cdParams(stack: 'flutter', backup: false))]) }) { return }
//   发布页只有 ENV / BRANCH / RELEASE_NOTE 三项；FORCE_BUILD / DRY_RUN 是运维高级选项，只给管理员。
//   Flutter 没有备用服，所以 backup: false（不出现 BACKUP_ONLY）。
// 本文件只为兼容旧写法 `properties([parameters(flutterParams(...))])`，行为与 cdParams 一致。

def call(Map cfg = [:]) {
    def c = [stack: 'flutter', backup: false] + cfg
    return cdParams(c)
}
