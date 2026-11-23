// 已停用。test 分支和 PR 改由 GitHub Webhook 触发 martechmng-be-ci：
// http://jenkins-hook.test.moyoung.com/github-webhook/
// 下面的脚本留下，只作为 webhook 不可用时的参照。
pipeline {
    agent { label 'build' }
    options {
        timestamps()
        disableConcurrentBuilds()
        buildDiscarder(logRotator(numToKeepStr: '40'))
    }
    triggers {
        cron('* * * * *')
    }
    stages {
        stage('检查 GitHub') {
            steps {
                withCredentials([usernamePassword(credentialsId: 'github-token', usernameVariable: 'GIT_USER', passwordVariable: 'GIT_TOKEN')]) {
                    script {
                        def testLine = sh(script: '''
                            set +x
                            git ls-remote "https://x-access-token:${GIT_TOKEN}@github.com/Ad-Quanta/martechmng-be.git" refs/heads/test
                        ''', returnStdout: true).trim()
                        def testSha = testLine.split()[0]

                        def prRaw = sh(script: '''
                            set +x
                            set +e
                            body=$(curl -fsS \
                              -H "Authorization: Bearer ${GIT_TOKEN}" \
                              -H "Accept: application/vnd.github+json" \
                              "https://api.github.com/repos/Ad-Quanta/martechmng-be/pulls?state=open&per_page=50")
                            code=$?
                            set -e
                            if [ "$code" -ne 0 ]; then
                              echo PR_ERROR
                            else
                              printf '%s' "$body"
                            fi
                        ''', returnStdout: true).trim()

                        def prev = currentBuild.previousBuild?.description ?: ''
                        def prevTest = ''
                        def prevPrs = [] as Set
                        prev.split('\n').each { line ->
                            if (line.startsWith('test=')) {
                                prevTest = line.substring(5).trim()
                            } else if (line.startsWith('prs=')) {
                                line.substring(4).split(',').each { sha ->
                                    if (sha.trim()) {
                                        prevPrs << sha.trim()
                                    }
                                }
                            }
                        }

                        def prError = prRaw.startsWith('PR_ERROR')
                        def pulls = []
                        if (!prError) {
                            def parsed = new groovy.json.JsonSlurper().parseText(prRaw)
                            if (parsed instanceof List) {
                                pulls = parsed
                            } else {
                                prError = true
                                echo 'PR 接口返回的不是列表，这一轮跳过 PR'
                            }
                        }
                        def wanted = prError ? [] : pulls.findAll { pr ->
                            pr.base.ref in ['test', 'master', 'main']
                        }
                        def prShas = (prError ? prevPrs : wanted.collect { it.head.sha }) as Set
                        currentBuild.description = "test=${testSha}\nprs=${prShas.join(',')}"

                        if (!prevTest) {
                            echo "第一次检查，记录 test ${testSha.take(7)} 和 ${prShas.size()} 个 PR，不补跑"
                            return
                        }
                        if (prevTest != testSha) {
                            echo "test 有新提交 ${prevTest.take(7)} -> ${testSha.take(7)}，开始验证"
                            build job: 'martechmng-be-ci',
                                parameters: [
                                    string(name: 'BRANCH', value: 'test'),
                                    string(name: 'BASE_SHA', value: ''),
                                    string(name: 'HEAD_SHA', value: ''),
                                    booleanParam(name: 'VERIFY_ONLY', value: false)
                                ],
                                wait: false
                        } else {
                            echo "test 没有新提交 ${testSha.take(7)}"
                        }

                        if (prError) {
                            echo '这一轮没有拉到 PR 列表，跳过 PR 检查'
                            return
                        }
                        wanted.each { pr ->
                            if (prevPrs.contains(pr.head.sha)) {
                                return
                            }
                            echo "PR ${pr.head.ref} 有新提交 ${pr.head.sha.take(7)}，只跑检查"
                            build job: 'martechmng-be-ci',
                                parameters: [
                                    string(name: 'BRANCH', value: pr.head.ref),
                                    string(name: 'BASE_SHA', value: pr.base.sha),
                                    string(name: 'HEAD_SHA', value: pr.head.sha),
                                    booleanParam(name: 'VERIFY_ONLY', value: true)
                                ],
                                wait: false
                        }
                    }
                }
            }
        }
    }
}
