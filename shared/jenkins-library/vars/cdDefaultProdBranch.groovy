// 各技术栈的默认主分支，唯一来源是 resources/cd/stacks/<栈>.yaml。
// 参数页（cdParams / goParams 等）和流水线共用，避免两边默认值不一致。
//   go / python / flutter → master；php / nextjs → main
// 项目 Jenkinsfile 显式写了 prodBranch 的，以显式值为准。

def call(Object stack = 'go') {
    def s = (stack ?: 'go').toString().trim().toLowerCase()
    if (s == 'next') {
        s = 'nextjs'
    }
    if (!(s in ['go', 'python', 'php', 'nextjs'])) {
        return 'master'
    }
    return (cdConfig.stackDefaults(s).prodBranch ?: 'master').toString()
}
