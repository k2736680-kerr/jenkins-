// 语言模板内部使用。任务请调用 goPipeline、phpPipeline 或 nodePipeline。

def call(Map cfg = [:]) {
    def image = (cfg.image ?: '').toString().trim()
    def testCmd = (cfg.testCmd ?: '').toString()
    def agentLabel = (cfg.label ?: 'build').toString().trim()
    def credentialsId = (cfg.credentialsId ?: 'github-token').toString().trim()
    def repo = (cfg.repo ?: '').toString().trim()
    def timeoutMin = (cfg.timeoutMinutes ?: 40) as int
    def checkMigrations = cfg.checkMigrations == true || cfg.checkMigrations?.toString() == 'true'
    def extraEnv = cfg.env instanceof Map ? cfg.env : [:]

    pipeline {
        agent { label agentLabel }
        options {
            timestamps()
            timeout(time: timeoutMin, unit: 'MINUTES')
            skipDefaultCheckout()
            buildDiscarder(logRotator(numToKeepStr: '20'))
        }
        stages {
            stage('检出') {
                steps {
                    script {
                        def headSha = com.company.JenkinsUtils.firstText(cfg.headSha, params['HEAD_SHA'])
                        def useBranch = com.company.JenkinsUtils.firstText(cfg.branch, params['BRANCH'], 'test')
                        if (headSha && repo) {
                            checkout([
                                $class: 'GitSCM',
                                branches: [[name: headSha]],
                                userRemoteConfigs: [[
                                    url          : repo,
                                    credentialsId: credentialsId,
                                    refspec      : '+refs/heads/*:refs/remotes/origin/* +refs/pull/*/head:refs/remotes/origin/pr/*'
                                ]]
                            ])
                        } else if (repo) {
                            git url: repo, branch: useBranch, credentialsId: credentialsId
                        } else {
                            checkout scm
                        }
                        sh 'git log -1 --format="commit %h  %s"'
                        env.GIT_SHA = sh(script: 'git rev-parse --short HEAD', returnStdout: true).trim()
                        env.GIT_FULL = sh(script: 'git rev-parse HEAD', returnStdout: true).trim()
                        env.GIT_SUBJECT = sh(script: 'git log -1 --format=%s', returnStdout: true).trim()
                        env.GIT_AUTHOR = sh(script: 'git log -1 --format=%an', returnStdout: true).trim()
                        def branchName = sh(script: 'git rev-parse --abbrev-ref HEAD', returnStdout: true).trim()
                        if (branchName == 'HEAD') {
                            branchName = useBranch
                        }
                        env.GIT_BRANCH_NAME = branchName
                        currentBuild.displayName = "#${env.BUILD_NUMBER} ${env.GIT_AUTHOR} ${env.GIT_SHA}"
                        currentBuild.description = (env.GIT_SUBJECT ?: '').take(40)
                        echo "sha=${env.GIT_SHA} author=${env.GIT_AUTHOR} branch=${branchName} image=${image}"
                    }
                }
            }
            stage('验证') {
                steps {
                    script {
                        if (checkMigrations) {
                            sh '''
                                set -euo pipefail
                                if [ -n "${CHANGE_ID:-}" ] || { [ -n "${BASE_SHA:-}" ] && [ -n "${HEAD_SHA:-}" ]; }; then
                                  echo "== 校验 migrations =="
                                  if [ -n "${CHANGE_ID:-}" ]; then
                                    git fetch --no-tags --depth=1 origin "${CHANGE_TARGET}"
                                    MIG_BASE=$(git rev-parse "origin/${CHANGE_TARGET}")
                                    MIG_HEAD="${GIT_COMMIT:-$HEAD_SHA}"
                                  else
                                    MIG_BASE="$BASE_SHA"
                                    MIG_HEAD="$HEAD_SHA"
                                  fi
                                  echo "base=$MIG_BASE head=$MIG_HEAD"
                                  bash .github/scripts/validate-new-migrations.sh "$MIG_BASE" "$MIG_HEAD"
                                else
                                  echo "== 跳过 migrations 校验（不是 PR）=="
                                fi
                            '''
                        }
                        dockerTest(image: image, testCmd: testCmd, env: extraEnv)
                    }
                }
            }
        }
        post {
            success {
                echo "CI SUCCESS sha=${env.GIT_SHA}"
            }
            failure {
                echo "CI FAILED sha=${env.GIT_SHA}"
            }
        }
    }
}
