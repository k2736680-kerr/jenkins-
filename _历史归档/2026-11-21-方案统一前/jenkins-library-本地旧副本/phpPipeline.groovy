// PHP 公共 CI。镜像与检查项读 phpSettings（参数 / 环境变量 / 默认）。
// 带测试服发布请用 phpCdPipeline；本入口只做验证。

def call(Map cfg = [:]) {
    def resolved = phpSettings(cfg)
    def merged = new LinkedHashMap(cfg)
    merged.image = resolved.image
    merged.testCmd = resolved.testCmd
    merged.env = resolved.env
    merged.checkMigrations = false
    ciPipeline(merged)
}
