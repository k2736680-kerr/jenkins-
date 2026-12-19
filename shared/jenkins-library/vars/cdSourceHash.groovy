// 计算「影响镜像内容」的指纹（第二阶段，方式 A）。
// 默认排除纯部署/文档；可用 build.ignorePaths 按项目追加（如确认未 COPY 进镜像的 docker/*.conf）。
// 返回：[hash: 12 位 hex, fileCount: N, excludes: [...]]

def call(Map img, Map opts = [:]) {
    return compute(img, opts)
}

def compute(Map img, Map opts = [:]) {
    def test = img?.envs?.test ?: [:]
    def build = (test.build instanceof Map) ? test.build : [:]
    def excludes = defaultExcludes()
    collectIgnore(excludes, build.ignorePaths)
    collectIgnore(excludes, build.ignorePath)
    collectIgnore(excludes, opts.ignorePaths)
    excludes = excludes.findAll { it?.toString()?.trim() }.collect { it.toString().trim() }.unique()

    def meta = []
    meta << "dockerfile=${build.dockerfile ?: ''}"
    meta << "context=${build.context ?: '.'}"
    meta << "goBuildImage=${test.goBuildImage ?: build.goBuildImage ?: ''}"
    meta << "runtimeImage=${test.runtimeImage ?: ''}"
    meta << "composerImage=${build.composerImage ?: ''}"
    meta << "nodeImage=${env.CD_NODE_IMAGE ?: ''}"
    meta << "pythonImage=${env.CD_PYTHON_IMAGE ?: ''}"
    if (build.buildArgs instanceof Map) {
        build.buildArgs.keySet().toList().sort().each { k ->
            meta << "buildArg.${k}=${build.buildArgs[k]}"
        }
    }
    (build.extraImages ?: []).each { ex ->
        meta << "extra=${ex?.placeholder}|${ex?.dockerfile}|${ex?.imageRepo}|${ex?.prodImageRepo ?: ''}|${ex?.context ?: ''}"
    }

    // 一次取出 HEAD 全部 blob：<mode> <type> <hash>\t<path>
    def tree = sh(returnStdout: true, script: 'git ls-tree -r HEAD').trim()
    def lines = []
    def total = 0
    if (tree) {
        tree.readLines().each { line ->
            def tab = line.indexOf('\t')
            if (tab < 0) {
                return
            }
            def metaPart = line.substring(0, tab)
            def path = line.substring(tab + 1)
            total++
            if (pathExcluded(path, excludes)) {
                return
            }
            def parts = metaPart.tokenize(' ')
            if (parts.size() < 3 || parts[1] != 'blob') {
                return
            }
            lines << "${parts[2]}  ${path}"
        }
    }
    lines = lines.sort()
    def payload = lines.join('\n') + (lines ? '\n' : '') + '---META---\n' + meta.sort().join('\n') + '\n'
    writeFile file: '.cd-source-hash.payload', text: payload
    def hash = sh(returnStdout: true, script: "sha256sum .cd-source-hash.payload | awk '{print substr(\$1,1,12)}'").trim()
    if (!hash || hash.size() < 12) {
        error("计算源码指纹失败：hash=${hash}")
    }
    echo "[source-hash] hash=${hash} files=${lines.size()}/${total} excludes=${excludes.size()}"
    return [
        hash      : hash,
        fileCount : lines.size(),
        totalFiles: total,
        excludes  : excludes,
        meta      : meta.sort(),
    ]
}

def collectIgnore(List into, Object raw) {
    if (raw == null) {
        return
    }
    if (raw instanceof List) {
        raw.each { if (it) { into << it.toString().trim() } }
    } else if (raw.toString().trim()) {
        into << raw.toString().trim()
    }
}

def defaultExcludes() {
    return [
        'docker/docker-compose.yaml',
        'docker/docker-compose.yml',
        'docker/docker-compose.override.yaml',
        'docker/docker-compose.override.yml',
        'docker/health.txt',
        'docs/**',
        '*.md',
        '.github/**',
        'Jenkinsfile',
        '.cd-source-hash.payload',
    ]
}

/** 支持精确路径、*.ext（任意目录）、dir/**、dir/ 前缀、单段 * glob。 */
boolean pathExcluded(String path, List excludes) {
    def p = path.toString()
    for (def raw : excludes) {
        def pat = raw?.toString()?.trim()
        if (!pat) {
            continue
        }
        if (pat.endsWith('/**')) {
            def pre = pat.substring(0, pat.length() - 3)
            if (p == pre || p.startsWith(pre + '/')) {
                return true
            }
            continue
        }
        if (pat.endsWith('/')) {
            if (p.startsWith(pat) || p == pat.substring(0, pat.length() - 1)) {
                return true
            }
            continue
        }
        if (pat.startsWith('*.') && pat.indexOf('*', 1) < 0) {
            def suf = pat.substring(1)
            if (p.toLowerCase().endsWith(suf.toLowerCase())) {
                return true
            }
            continue
        }
        if (pat.contains('*')) {
            def idx = pat.indexOf('*')
            def a = pat.substring(0, idx)
            def b = pat.substring(idx + 1)
            if (!b.contains('*') && p.startsWith(a) && p.endsWith(b) && p.length() >= a.length() + b.length()) {
                return true
            }
            continue
        }
        if (p == pat) {
            return true
        }
    }
    return false
}
