// 读 Dockerfile 里的 `ARG <name>=<value>`，返回 value；没有返回 ''。
// 用于从业务仓 Dockerfile 确定 CI 镜像（GO_IMAGE / PYTHON_IMAGE / NODE_IMAGE），保证测试和正式构建用同一版本。

def call(String dockerfile, String argName) {
    if (!dockerfile || !fileExists(dockerfile)) {
        return ''
    }
    def prefix = "ARG ${argName}="
    for (def raw : readFile(dockerfile).readLines()) {
        def s = raw.trim()
        if (s.startsWith(prefix)) {
            return s.substring(prefix.length()).trim()
        }
    }
    return ''
}
