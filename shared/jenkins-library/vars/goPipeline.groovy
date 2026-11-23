// Go 验证。镜像、命令和覆盖率读调用参数或环境变量，没有则用模板默认值。
// 带测试/正式双环境发布请用 goCdPipeline；本入口只做验证。
// 已有审批/部署的任务不要调用本入口，请用 goCheckout / goVerify / goTest 组合。

def call(Map cfg = [:]) {
    def resolved = goSettings(cfg)
    def merged = new LinkedHashMap(cfg)
    merged.image = resolved.image
    merged.testCmd = resolved.testCmd
    merged.env = resolved.env
    ciPipeline(merged)
}
