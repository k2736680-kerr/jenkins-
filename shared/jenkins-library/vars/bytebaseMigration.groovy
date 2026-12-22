// 是否需要做数据库变更：仓库里有 bytebase/ 目录才算接入（打包阶段在业务仓里判断）。
def enabled() {
    return fileExists('bytebase')
}

def pack(String app) {
    if (!enabled()) {
        env.CD_BB_ENABLED = 'false'
        echo "Bytebase: 仓库没有 bytebase/ 目录，跳过数据库变更"
        return
    }
    env.CD_BB_ENABLED = 'true' 
    def source = pwd()
    dir(pwd(tmp: true)) {
        writeFile file: '.bytebase-migrate.py', text: libraryResource('bytebase-migrate.py')
        withEnv(["BB_SOURCE=${source}", "BB_APP=${app}"]) {
            sh '''
                set -eu
                BB_COMMIT=$(git -C "$BB_SOURCE" rev-parse HEAD)
                export BB_COMMIT
                trap 'rm -f .bytebase-source.tar' EXIT
                paths=$(git -C "$BB_SOURCE" ls-tree --name-only "$BB_COMMIT" -- bytebase migrations database/migrations)
                if [ -n "$paths" ]; then
                    git -C "$BB_SOURCE" archive --format=tar "$BB_COMMIT" -- $paths > .bytebase-source.tar
                else
                    tar -cf .bytebase-source.tar -T /dev/null
                fi
                docker run --rm --network none -u "$(id -u):$(id -g)" -e BB_COMMIT \
                    -v "$PWD:/work" -w /work python:3.10-slim python3 .bytebase-migrate.py pack "$BB_APP"
            '''
        }
        stash name: 'bytebase-migrations', includes: '.bytebase-migrations.json'
    }
}

def call(String app, String track) {
    if (env.CD_BB_ENABLED != 'true' || !(track in ['test', 'prod'])) {
        return false
    }
    def tmpResult = [status: 0, preview: '', summary: '']
    int status = dir(pwd(tmp: true)) {
        unstash 'bytebase-migrations'
        writeFile file: '.bytebase-migrate.py', text: libraryResource('bytebase-migrate.py')
        writeFile file: '.bytebase-cutover.json', text: libraryResource('bytebase-cutover.json')
        sh 'rm -f .bytebase-preview.txt .bytebase-summary.json'
        int st = timeout(time: 16, unit: 'MINUTES') {
            withEnv(["BB_APP=${app}", "BB_TRACK=${track}"]) {
                withCredentials([usernamePassword(credentialsId: 'bytebase-jenkins-migrations', usernameVariable: 'BB_USER', passwordVariable: 'BB_KEY')]) {
                    sh(returnStatus: true, script: '''
                        set +x
                        docker run --rm -e BB_USER -e BB_KEY -v "$PWD:/work" -w /work python:3.10-slim \
                            python3 .bytebase-migrate.py run "$BB_APP" "$BB_TRACK"
                    ''')
                }
            }
        }
        if (fileExists('.bytebase-preview.txt')) {
            tmpResult.preview = readFile('.bytebase-preview.txt')
        }
        if (fileExists('.bytebase-summary.json')) {
            tmpResult.summary = readFile('.bytebase-summary.json')
        }
        return st
    }
    if (track == 'test' && tmpResult.preview) {
        writeFile file: 'migration-preview.txt', text: tmpResult.preview
        archiveArtifacts artifacts: 'migration-preview.txt', allowEmptyArchive: true
        env.CD_MIGRATION_URL = "${env.BUILD_URL}artifact/migration-preview.txt"
        env.CD_MIGRATION_HAS_CHANGE = 'true'
        try {
            def meta = readJSON text: tmpResult.summary
            def names = (meta.files ?: []) as List
            env.CD_MIGRATION_SUMMARY = "Bytebase SQL 变更（${names.size()} 个）：${names.take(3).join(', ')}${names.size() > 3 ? ' 等' : ''}"
            if (meta.planUrl) {
                env.CD_BYTEBASE_PLAN_URL = meta.planUrl.toString()
            }
        } catch (Throwable ignored) {
            env.CD_MIGRATION_SUMMARY = 'Bytebase SQL 变更（请点链接核对）'
        }
    }
    if (status == 78) {
        return false
    }
    if (status != 0) {
        error("Bytebase migration check failed for ${app}/${track} (exit ${status})")
    }
    return true
}

String approvalNotice() {
    def notice = (env.CD_MIGRATION_HAS_CHANGE == 'true')
        ? "⚠️ 数据库变更：${env.CD_MIGRATION_SUMMARY}\n查看 SQL 预演与测试环境结果：${env.CD_MIGRATION_URL ?: env.BUILD_URL + 'console'}"
        : "数据库变更：${env.CD_MIGRATION_SUMMARY ?: '无'}"
    if (env.CD_BYTEBASE_PLAN_URL) {
        notice += "\nBytebase Plan：${env.CD_BYTEBASE_PLAN_URL}"
    }
    return notice
}

String descLink() {
    if (!env.CD_MIGRATION_URL) {
        return ''
    }
    return "<a href=\"${env.CD_MIGRATION_URL}\" target=\"_blank\">查看库表变更(${env.CD_MIGRATION_HAS_CHANGE == 'true' ? '有变更' : '无'})</a>"
}
