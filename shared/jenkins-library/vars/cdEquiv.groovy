// 迁移校验工具：同一项目的「旧 Jenkinsfile 配置」和「精简后配置」经三层合并后，有效配置是否一致。
// 只在 sandbox 里跑；不构建、不部署、不连目标机。
//   cdEquiv('php', OLD_CFG, NEW_CFG)
// 比较：cdConfig 合并后的整份配置 + 各栈 *ImageSettings / *Settings 的解析结果。
// 旧版已删除的字段（requireAiReview 等）两边都忽略。

def call(String stack, Map oldCfg, Map newCfg) {
    def ignore = ['requireAiReview', 'skipDeployOnDocsOnly'] as Set
    def strip = { Map m ->
        def c = new LinkedHashMap(m)
        ignore.each { c.remove(it) }
        return c
    }
    def a = cdConfig(stack, strip(oldCfg))
    def b = cdConfig(stack, strip(newCfg))
    def sa = canon(a)
    def sb = canon(b)
    def problems = []
    if (sa != sb) {
        problems << diffText('合并后配置', a, b)
    }
    def settingsFn = [go: ['goSettings', 'goImageSettings'], php: ['phpSettings', 'phpImageSettings'],
                      python: ['pythonSettings', 'pythonImageSettings'], nextjs: ['nextjsSettings', 'nextjsImageSettings']][stack]
    if (settingsFn) {
        def r1 = [settings: callSettings(settingsFn[0], a), image: callSettings(settingsFn[1], a)]
        def r2 = [settings: callSettings(settingsFn[0], b), image: callSettings(settingsFn[1], b)]
        if (canon(r1) != canon(r2)) {
            problems << diffText('解析后设置', r1, r2)
        }
    }
    if (problems) {
        error('EQUIV DIFF\n' + problems.join('\n'))
    }
    echo "EQUIV OK ${stack} ${a.projectName}"
}

def callSettings(String fn, Map cfg) {
    // 解析函数可能依赖 Jenkins 步骤，失败时返回错误文本（两边一致也算一致）
    try {
        return "${fn}"(cfg)
    } catch (Throwable t) {
        return [error: t.message]
    }
}

@NonCPS
def canon(Object v) {
    return groovy.json.JsonOutput.toJson(clean(v))
}

@NonCPS
def clean(Object v) {
    if (v instanceof Map) {
        def out = new TreeMap()
        v.each { k, x -> out[k.toString()] = clean(x) }
        return out
    }
    if (v instanceof Collection) {
        return v.collect { clean(it) }
    }
    if (v instanceof Closure) {
        return '<closure>'
    }
    if (v == null || v instanceof Number || v instanceof Boolean) {
        return v
    }
    return v.toString()
}

@NonCPS
def diffText(String what, Object a, Object b) {
    def fa = flat('', clean(a))
    def fb = flat('', clean(b))
    def lines = []
    (fa.keySet() + fb.keySet()).unique().sort().each { k ->
        if (fa[k] != fb[k]) {
            lines << "  ${what}.${k}: 旧=${fa[k]} 新=${fb[k]}"
        }
    }
    return lines.join('\n')
}

@NonCPS
def flat(String prefix, Object v) {
    def out = [:]
    if (v instanceof Map) {
        v.each { k, x -> out.putAll(flat(prefix ? "${prefix}.${k}" : k.toString(), x)) }
    } else if (v instanceof Collection) {
        v.eachWithIndex { x, i -> out.putAll(flat("${prefix}[${i}]", x)) }
    } else {
        out[prefix] = v
    }
    return out
}
