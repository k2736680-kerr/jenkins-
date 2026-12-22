// 参数页刷新保护。
//
// 流水线用 properties() 自己生成参数；任务刚换成新脚本时，第一次运行用的还是旧参数定义，
// 这时 DRY_RUN 这类新参数拿不到（API 传了也会被丢弃，params 里读到的是调用 properties() 之后的默认值 false）。
// 如果这次构建照常往下走，一次本想「演练」的触发就会变成真发布。
//
// 用法（必须把 properties() 包进来，因为要在它之前检查旧参数定义）：
//   if (cdParamsGuard { properties([parameters(...)]) }) { return }
// 返回 true = 参数页刚刚更新：这次构建以 NOT_BUILT 结束，什么都不做；重新点「发布」即可。

def call(Closure define) {
    def stale = (params['DRY_RUN'] == null)
    define.call()
    if (!stale) {
        return false
    }
    echo '参数页已更新为新版本：本次构建不做任何事，请重新点「发布」。'
    currentBuild.result = 'NOT_BUILT'
    currentBuild.description = '参数页已更新，请重新点「发布」'
    return true
}
