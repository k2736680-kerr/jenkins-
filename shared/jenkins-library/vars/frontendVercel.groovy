// frontendCdPipeline 的 Vercel 部署方式：
//   源码仓 → 合并推送到 Vercel 关联仓同名分支 → 等 Vercel 机器人在 GitHub 上把部署状态标成功。
//   测试环境 = Vercel Preview（testBranch），生产环境 = Vercel Production（prodBranch）。
//
// 用法：
//   frontendCdPipeline(projectName: 'martechmng-fe', repo: 'https://github.com/Ad-Quanta/martechmng-fe.git',
//       prodBranch: 'master', prodTarget: 'Vercel Production',
//       provider: frontendVercel(sourceRepo: 'https://github.com/Ad-Quanta/martechmng-fe.git',
//                                vercelRepo : 'https://github.com/zenglinx/martechmng-fe.git',
//                                vercelSlug : 'zenglinx/martechmng-fe'))
//
// 字段：sourceRepo / vercelRepo / vercelSlug(owner/repo，查部署状态用) / credentialsId(github-token)
//       gitUser / gitEmail（合并提交署名）/ waitMinutes(默认 20)

def call(Map v) {
    def credentialsId = (v.credentialsId ?: 'github-token').toString()
    def gitUser = (v.gitUser ?: 'Frank Zeng').toString()
    def gitEmail = (v.gitEmail ?: 'gump.zeng@gmail.com').toString()
    def waitMin = (v.waitMinutes ?: 20) as int
    return [
        fetch: { Map c ->
            withEnv(["SOURCE_REPO=${v.sourceRepo}", "VERCEL_REPO=${v.vercelRepo}"]) {
                withCredentials([gitUsernamePassword(credentialsId: credentialsId, gitToolName: 'Default')]) {
                    sh '''#!/bin/bash
set -euo pipefail
git init --quiet
git remote add source "$SOURCE_REPO"
git remote add vercel "$VERCEL_REPO"
git fetch --no-tags source "refs/heads/$CD_BRANCH:refs/remotes/source/$CD_BRANCH"
git fetch --no-tags vercel "refs/heads/$CD_BRANCH:refs/remotes/vercel/$CD_BRANCH"
git checkout --quiet --detach "source/$CD_BRANCH"
if [ -n "${SOURCE_SHA:-}" ] && [ "$(git rev-parse HEAD)" != "$SOURCE_SHA" ]; then
  git checkout --quiet --detach "$SOURCE_SHA"
fi
'''
                }
            }
        },
        deploy: { Map c ->
            withEnv(["GIT_USER_NAME=${gitUser}", "GIT_USER_EMAIL=${gitEmail}"]) {
                withCredentials([gitUsernamePassword(credentialsId: credentialsId, gitToolName: 'Default')]) {
                    sh '''#!/bin/bash
set -euo pipefail
git checkout --quiet --detach "vercel/$CD_BRANCH"
git config user.name "$GIT_USER_NAME"
git config user.email "$GIT_USER_EMAIL"
if ! git merge-base --is-ancestor "$SOURCE_SHA" HEAD; then
    git merge --no-ff --no-edit "$SOURCE_SHA"
    git push vercel "HEAD:refs/heads/$CD_BRANCH"
fi
git rev-parse HEAD > deployment-sha
'''
                }
            }
            env.DEPLOY_SHA = readFile('deployment-sha').trim()
            env.CD_DESC_EXTRA = "部署 ${env.SOURCE_SHA.take(8)} → ${env.DEPLOY_SHA.take(8)}"
        },
        check: { Map c ->
            timeout(time: waitMin, unit: 'MINUTES') {
                withEnv(["VERCEL_SLUG=${v.vercelSlug}"]) {
                    withCredentials([usernamePassword(credentialsId: credentialsId, usernameVariable: 'GH_USER', passwordVariable: 'GH_TOKEN')]) {
                        def environment = env.CD_TRACK == 'prod' ? 'Production' : 'Preview'
                        waitUntil(initialRecurrencePeriod: 12000, quiet: true) {
                            def deployments = sh(returnStdout: true, script: '''#!/bin/bash
set -eu
curl -fsS --retry 2 --max-time 25 -H "Authorization: Bearer $GH_TOKEN" "https://api.github.com/repos/$VERCEL_SLUG/deployments?sha=$DEPLOY_SHA"
''')
                            def deploymentId = vercelDeploymentId(deployments, environment)
                            if (!deploymentId) {
                                return false
                            }
                            def statuses
                            withEnv(["VERCEL_DEPLOYMENT_ID=" + deploymentId]) {
                                statuses = sh(returnStdout: true, script: '''#!/bin/bash
set -eu
curl -fsS --retry 2 --max-time 25 -H "Authorization: Bearer $GH_TOKEN" "https://api.github.com/repos/$VERCEL_SLUG/deployments/$VERCEL_DEPLOYMENT_ID/statuses?per_page=1"
''')
                            }
                            def state = vercelDeploymentState(statuses)
                            def stateZh = [pending: '等待中', queued: '排队中', in_progress: '部署中', success: '成功', failure: '失败', error: '异常', inactive: '已失效'][state] ?: state
                            echo "Vercel ${environment} 部署 ${env.DEPLOY_SHA.take(8)} 状态：${stateZh}"
                            if (state in ['failure', 'error', 'inactive']) {
                                error("Vercel ${environment} 部署失败，状态：${stateZh}（${state}）")
                            }
                            return state == 'success'
                        }
                    }
                }
            }
        },
    ]
}

@NonCPS
String vercelDeploymentId(String payload, String environment) {
    def deployments = new groovy.json.JsonSlurper().parseText(payload)
    def deployment = deployments.find { it.creator.login == 'vercel[bot]' && it.environment == environment }
    return deployment?.id?.toString()
}

@NonCPS
String vercelDeploymentState(String payload) {
    def statuses = new groovy.json.JsonSlurper().parseText(payload)
    return statuses ? statuses[0].state.toString() : 'pending'
}
