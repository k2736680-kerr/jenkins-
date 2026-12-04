// 按 goImageSettings 整理出的环境配置生成 docker-compose.yaml 文本。
// 镜像名先写成占位符 __IMAGE__，由部署脚本替换（回滚时换成上一版）。
//
// 每个服务统一带：image、container_name、restart、env_file、environment、extra_hosts、volumes、logging。
// 项目要的任何其他 compose 键，写在 deploy.services[].compose 里原样合并，不用改本模板。
//
// existingOptional：宿主上确实存在的「可选挂载」源路径列表，不存在的可选挂载不渲染。

def call(Map e, List existingOptional = []) {
    return render(e, existingOptional)
}

@NonCPS
def render(Map e, List existingOptional) {
    def d = e.deploy as Map
    def baseEnv = [
        TZ: 'Asia/Shanghai',
    ]
    baseEnv.putAll(d.environment as Map)

    def mountLines = []
    (d.mounts as List).each { mm ->
        def m = mm as Map
        if (m.optional == true && !existingOptional.contains(m.src)) {
            return
        }
        mountLines << "${m.src}:${m.dst}:${m.mode ?: 'rw'}".toString()
    }

    def services = [:]
    (d.services as List).each { sx ->
        def s = sx as Map
        def svc = new LinkedHashMap()
        svc.image = s.image ? s.image.toString() : '__IMAGE__'
        svc.container_name = s.container
        svc.restart = d.restart
        if (e.envFile) {
            svc.env_file = e.envFile
        }
        if (s.ports) {
            svc.ports = s.ports
        }
        if (s.entrypoint) {
            svc.entrypoint = s.entrypoint
        }
        if (s.command) {
            svc.command = s.command
        }
        def env = new LinkedHashMap(baseEnv)
        env.putAll(s.env as Map)
        svc.environment = env
        def vols = s.mounts != null ? (s.mounts as List).collect { it.toString() } : mountLines
        if (vols) {
            svc.volumes = vols
        }
        if (d.extraHosts) {
            svc.extra_hosts = d.extraHosts
        }
        svc.logging = d.logging
        deepMerge(svc, s.compose as Map)
        services[s.name] = svc
    }

    def doc = new LinkedHashMap()
    doc.services = services
    deepMerge(doc, d.composeExtra as Map)

    def header = "# 由 Jenkins 流水线生成，每次发布重写，请勿手改。手改请写 docker-compose.override.yaml。\n"
    return header + yaml(doc, 0) + "\n"
}

@NonCPS
def deepMerge(Map into, Map from) {
    if (!from) {
        return into
    }
    from.each { k, v ->
        if (v instanceof Map && into[k] instanceof Map) {
            deepMerge(into[k] as Map, v as Map)
        } else {
            into[k] = v
        }
    }
    return into
}

/** 最小 YAML 输出：Map、List、标量。字符串一律用双引号（JSON 转义，是合法 YAML）。 */
@NonCPS
def yaml(Object v, int indent) {
    def pad = ' ' * indent
    if (v instanceof Map) {
        def m = v as Map
        if (m.isEmpty()) {
            return '{}'
        }
        def sb = new StringBuilder()
        def first = true
        m.each { k, val ->
            if (!first) {
                sb.append('\n')
            }
            first = false
            sb.append(pad).append(key(k.toString())).append(':')
            if ((val instanceof Map && !(val as Map).isEmpty()) || (val instanceof List && !(val as List).isEmpty())) {
                sb.append('\n').append(yaml(val, indent + 2))
            } else {
                sb.append(' ').append(scalar(val))
            }
        }
        return sb.toString()
    }
    if (v instanceof List) {
        def l = v as List
        def sb = new StringBuilder()
        def first = true
        l.each { val ->
            if (!first) {
                sb.append('\n')
            }
            first = false
            if (val instanceof Map && !(val as Map).isEmpty()) {
                def inner = yaml(val, indent + 2)
                sb.append(pad).append('- ').append(inner.substring(indent + 2))
            } else if (val instanceof List && !(val as List).isEmpty()) {
                sb.append(pad).append('-\n').append(yaml(val, indent + 2))
            } else {
                sb.append(pad).append('- ').append(scalar(val))
            }
        }
        return sb.toString()
    }
    return pad + scalar(v)
}

@NonCPS
def key(String k) {
    return (k ==~ /[A-Za-z_][A-Za-z0-9_.\-]*/) ? k : groovy.json.JsonOutput.toJson(k)
}

@NonCPS
def scalar(Object v) {
    if (v == null) {
        return 'null'
    }
    if (v instanceof Boolean || v instanceof Number) {
        return v.toString()
    }
    if (v instanceof Map) {
        return '{}'
    }
    if (v instanceof List) {
        return '[]'
    }
    return groovy.json.JsonOutput.toJson(v.toString())
}
