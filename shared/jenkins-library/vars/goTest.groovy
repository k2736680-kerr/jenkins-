// 给已有流水线用的 Go 测试步骤。配置来自参数或环境变量。

def call(Map cfg = [:]) {
    def resolved = goSettings(cfg)
    // 有 git 才设置 safe.directory。官方 alpine 没有 git，无条件执行会以 127 失败。
    // git config 失败仍失败（不用 || true），后面的测试失败也不会被这次判断吞掉。
    def testCmd = 'if command -v git >/dev/null 2>&1; then git config --global --add safe.directory /src; fi && ' + resolved.testCmd
    dockerTest(
        image: resolved.image,
        testCmd: testCmd,
        env: resolved.env,
        registryCredential: cfg.registryCredential,
    )
}
