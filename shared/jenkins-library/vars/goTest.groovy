// 给已有流水线用的 Go 测试步骤。配置来自参数或环境变量。

def call(Map cfg = [:]) {
    def resolved = goSettings(cfg)
    dockerTest(image: resolved.image, testCmd: resolved.testCmd, env: resolved.env)
}
