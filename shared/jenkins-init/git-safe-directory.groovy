// 持久化 git safe.directory，避免 Jenkins 容器重建后 file:// 检出 jenkins-library-mirror 报 dubious ownership。
// 说明：file:// 会派生 git-upload-pack，仅靠 docker-compose 里的 GIT_CONFIG_KEY_3=safe.directory=* 无法覆盖该路径检查；
// 写入 /etc/gitconfig（--system）可让任意 $HOME 下的 git 与 git-upload-pack 均生效。

def dirs = [
    '/var/jenkins_home/jenkins-library-mirror',
    '/var/jenkins_home/jenkins-library-mirror/.git',
]

def run = { List<String> cmd ->
    def proc = new ProcessBuilder(cmd as String[]).redirectErrorStream(true).start()
    def out = proc.inputStream.text
    def rc = proc.waitFor()
    return [rc: rc, out: out]
}

def existing = run(['git', 'config', '--system', '--get-all', 'safe.directory']).out
    .readLines()
    .collect { it.trim() }
    .toSet()

dirs.each { d ->
    if (!existing.contains(d)) {
        def res = run(['git', 'config', '--system', '--add', 'safe.directory', d])
        if (res.rc == 0) {
            println("[git-safe-directory] added ${d}")
        } else {
            println("[git-safe-directory][WARN] failed to add ${d}: rc=${res.rc} ${res.out.trim()}")
        }
    } else {
        println("[git-safe-directory] already present: ${d}")
    }
}
