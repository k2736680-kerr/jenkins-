// 汇总 Go 测试配置。调用参数优先，其次用流水线环境变量，最后用模板默认值。

def call(Map cfg = [:]) {
    // CI 与正式构建用同一个 Go 版本：显式参数 > 环境变量 > 业务仓 Dockerfile 的 ARG GO_IMAGE。
    // Dockerfile 要等 checkout 之后才在 workspace 里，由 goCdPipeline 在检出后补齐。
    def image = firstText(cfg.image, env.GO_IMAGE, '')
    def testCmd = firstText(cfg.testCmd, env.TEST_CMD, 'make test-ci')
    def extra = com.company.JenkinsUtils.mergeEnv(cfg.env instanceof Map ? cfg.env : null)
    def pipelineEnv = env.getEnvironment()
    ['GOPROXY', 'SERVICES_COVER_MIN', 'HANDLERS_COVER_MIN', 'MIDDLEWARE_COVER_MIN'].each { key ->
        if (!extra.containsKey(key)) {
            def value = pipelineEnv.get(key)?.toString()?.trim()
            if (value) {
                extra.put(key, value)
            }
        }
    }
    if (!extra.containsKey('GOPROXY')) {
        extra.put('GOPROXY', 'https://goproxy.cn,direct')
    }
    return [image: image, testCmd: testCmd, env: extra]
}

def firstText(a, b, c) {
    for (def item : [a, b, c]) {
        def text = item?.toString()?.trim()
        if (text && text != 'null') {
            return text
        }
    }
    return ''
}

