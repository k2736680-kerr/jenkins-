// 兼容壳：参数统一由 cdParams 生成（cdCore 已自动调用，项目 Jenkinsfile 不需要再写）。
def call(Map cfg = [:]) {
    return cdParams([stack: 'nextjs'] + cfg)
}
