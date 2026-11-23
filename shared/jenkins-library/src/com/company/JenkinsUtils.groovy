package com.company

// 三个语言模板共用的纯函数。检出和 docker 命令由 vars/ciPipeline.groovy 执行。
class JenkinsUtils implements Serializable {

    @NonCPS
    static Map mergeEnv(Map incoming) {
        def merged = new LinkedHashMap()
        if (incoming != null) {
            for (def entry : incoming.entrySet()) {
                def value = entry.value == null ? '' : entry.value.toString()
                merged.put(entry.key.toString(), value)
            }
        }
        return merged
    }

    @NonCPS
    static String firstText(Object a, Object b = null, Object c = null) {
        for (def item : [a, b, c]) {
            def text = item?.toString()?.trim()
            if (text) {
                return text
            }
        }
        return ''
    }

    @NonCPS
    static Map packDocker(Map extraEnv, String image, String testCmd) {
        def name = image?.trim()
        if (!(name ==~ /[A-Za-z0-9][A-Za-z0-9_.:\/-]*/)) {
            throw new IllegalArgumentException("镜像名不合法: ${image}")
        }
        if (!testCmd?.trim()) {
            throw new IllegalArgumentException('testCmd 不能为空')
        }
        def envPairs = ["GO_IMAGE=${name}", "TEST_CMD=${testCmd}"]
        def flags = ['-e HTTP_PROXY', '-e HTTPS_PROXY', '-e NO_PROXY', '-e TEST_CMD']
        if (extraEnv != null) {
            for (def entry : extraEnv.entrySet()) {
                def key = entry.key.toString()
                if (!(key ==~ /[A-Za-z_][A-Za-z0-9_]*/)) {
                    throw new IllegalArgumentException("环境变量名不合法: ${key}")
                }
                envPairs.add("${key}=${entry.value}")
                flags.add("-e ${key}")
            }
        }
        return [envPairs: envPairs, flags: flags.join(' ')]
    }
}
