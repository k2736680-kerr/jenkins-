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
    int status = dir(pwd(tmp: true)) {
        unstash 'bytebase-migrations'
        writeFile file: '.bytebase-migrate.py', text: libraryResource('bytebase-migrate.py')
        writeFile file: '.bytebase-cutover.json', text: libraryResource('bytebase-cutover.json')
        timeout(time: 16, unit: 'MINUTES') {
            withEnv(["BB_APP=${app}", "BB_TRACK=${track}"]) {
                withCredentials([usernamePassword(credentialsId: 'bytebase-jenkins-migrations', usernameVariable: 'BB_USER', passwordVariable: 'BB_KEY')]) {
                    sh(returnStatus: true, script: '''
                        set +x
                        docker run --rm -e BB_USER -e BB_KEY -v "$PWD:/work:ro" -w /work python:3.10-slim \
                            python3 .bytebase-migrate.py run "$BB_APP" "$BB_TRACK"
                    ''')
                }
            }
        }
    }
    if (status == 78) {
        return false
    }
    if (status == 79) {
        return 'laravel'
    }
    if (status != 0) {
        error("Bytebase migration check failed for ${app}/${track} (exit ${status})")
    }
    return true
}
