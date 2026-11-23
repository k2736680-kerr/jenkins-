// Go 验证 + 发布（单任务）。
//
// testBranch：必须先向 test 提 PR。auto-ci 对当前 head 给出 No findings 后才允许构建，
//   验证通过后自动部署测试服（无需点发布）。直接推 test 不构建。
//   test 的合并由 webhook 在 AI 通过后自动完成。
//
// prodBranch 有两种入口：
//   A) PR 模式（PR_NUMBER 有值，master 的 PR 验完发过来）：
//      验证 PR head → 钉钉通知 + 等「发布到测试服」→ Jenkins 合并到 master
//      → 对合并结果复验（方案 A，保证「验过的」=「部署的」）→ 部署测试服
//      → 等「发布正式服」→ 正式服
//   B) push 模式（直接 push master，或人工补跑）：
//      验证 → 自动部署测试服 → 等「发布正式服」→ 正式服
//
// 人工卡点：PR 模式两次（开发点测发、有权限的人点正式）；push 模式一次（只听正式）。
// 合并用 GitHub API（squash）；复验失败时，若 master 仍停在本次合并提交就自动回退，否则只告警。
// 正式机权限/账号与目录规范见《服务器目录标准.md》；未提供正式机信息前勿臆造部署账号。
// 只要验证请用 goPipeline；本入口自带完整 pipeline{}，勿嵌进其他剧本。
//
// 钉钉：actionCard 卡片（关键词须含 GitHub）；构建日志走按钮；@ 对应人员（OIDC unionId）。

def call(Map cfg = [:]) {
    def resolved = goSettings(cfg)
    def repo = firstText(cfg.repo, env.REPO_URL)
    def credentialsId = firstText(cfg.credentialsId, env.CRED_ID, 'github-token')
    def agentLabel = firstText(cfg.label, 'build')
    def deployLabel = firstText(cfg.deployLabel, 'test-host')
    def timeoutMin = (cfg.timeoutMinutes ?: 40) as int
    def checkMigrations = cfg.checkMigrations == true || cfg.checkMigrations?.toString() == 'true'
    def dingtalkCredential = firstText(cfg.dingtalkCredential, 'dingtalk-webhook')
    def registryCredential = firstText(cfg.registryCredential, 'volcengine-registry')
    def apifoxCredential = firstText(cfg.apifoxCredential, 'apifox-token')
    def testBranch = firstText(cfg.testBranch, 'test')
    def prodBranch = firstText(cfg.prodBranch, 'master')
    def testDeployTarget = firstText(cfg.testDeployTarget, 'test-155')
    def prodDeployTarget = firstText(cfg.prodDeployTarget, 'prod')
    def projectName = firstText(cfg.projectName, 'app')
    def deployHost = firstText(cfg.deployHost, '10.0.30.155')
    def approvalHours = (cfg.approvalHours ?: 8) as int
    def prodApprovalHours = (cfg.prodApprovalHours ?: cfg.approvalHours ?: 24) as int
    def skipDeployOnDocsOnly = cfg.skipDeployOnDocsOnly != false
    // 缺省开启。只有显式 false 才允许直接推 test 就构建。
    def requireAiReview = !(cfg.requireAiReview == false || cfg.requireAiReview?.toString() == 'false')
    // PR 模式：由 webhook 在 master 的 PR 拿到 No findings 后带 PR_NUMBER 触发。
    def prNumber = firstText(cfg.prNumber, params['PR_NUMBER'])
    def prMode = prNumber != ''
    def verifyMergedResult = !(cfg.verifyMergedResult == false || cfg.verifyMergedResult?.toString() == 'false')
    def testApprovalHours = (cfg.testApprovalHours ?: approvalHours) as int

    pipeline {
        agent none
        options {
            timestamps()
            disableConcurrentBuilds()
            buildDiscarder(logRotator(numToKeepStr: '20'))
            skipDefaultCheckout()
        }
        stages {
            stage('验证') {
                agent { label agentLabel }
                options { timeout(time: timeoutMin, unit: 'MINUTES') }
                steps {
                    script {
                        def useBranch = firstText(cfg.branch, params['BRANCH'], env.BRANCH_NAME, testBranch)
                        goCheckout(
                            repo: repo,
                            credentialsId: credentialsId,
                            branch: useBranch,
                            headSha: firstText(cfg.headSha, params['HEAD_SHA'])
                        )

                        def branchName = (env.GIT_BRANCH_NAME ?: useBranch).toString().trim()
                        env.CD_BRANCH = branchName
                        env.CD_TEST_TARGET = testDeployTarget
                        env.CD_PROD_TARGET = prodDeployTarget
                        env.CD_PR_MODE = prMode ? 'true' : 'false'
                        env.CD_PR_NUMBER = prNumber
                        env.CD_PR_VERIFIED_SHA = env.GIT_FULL ?: ''
                        if (branchName == prodBranch) {
                            env.CD_TRACK = 'prod'
                            env.CD_ENV_LABEL = '正式分支'
                        } else if (branchName == testBranch) {
                            env.CD_TRACK = 'test'
                            env.CD_ENV_LABEL = '测试'
                        } else {
                            error("分支 ${branchName} 不在约定内（testBranch=${testBranch}, prodBranch=${prodBranch}）")
                        }
                        // PR 模式验的是 PR head，不能当 master 已经更新
                        if (prMode && env.CD_TRACK == 'prod') {
                            env.CD_PR_MODE = 'true'
                            echo "PR 模式：验证 PR #${prNumber} head=${env.GIT_SHA}，尚未合并进 ${prodBranch}"
                        }

                        env.SKIP_DEPLOY = 'false'
                        env.RUN_TEST = 'true'
                        if (skipDeployOnDocsOnly) {
                            def changed = sh(script: 'git show --pretty=format: --name-only HEAD', returnStdout: true).trim()
                            def files = changed ? changed.readLines().findAll { it?.trim() } : []
                            def docsOnly = !files.isEmpty() && files.every { it.startsWith('docs/api/') }
                            def swaggerBot = (env.GIT_AUTHOR ?: '').contains('github-actions') && (env.GIT_SUBJECT ?: '').contains('update swagger')
                            if (docsOnly || swaggerBot) {
                                env.SKIP_DEPLOY = 'true'
                                env.RUN_TEST = 'false'
                                currentBuild.displayName = "#${env.BUILD_NUMBER} 文档同步 ${env.GIT_SHA}"
                                currentBuild.description = "仅 API 文档同步，跳过发布｜${(env.GIT_SUBJECT ?: '').take(40)}"
                                echo 'docs-only/swagger sync detected, skip deploy'
                            }
                        }

                        if (requireAiReview && env.CD_TRACK == 'test' && env.SKIP_DEPLOY != 'true') {
                            def gate = testAiGate(repo, credentialsId, env.GIT_FULL, testBranch)
                            if (gate != 'clean') {
                                error("测试分支不构建：${aiGateReason(gate)}。请向 ${testBranch} 提 PR，等 auto-ci 结论为 No findings 后再自动合并。当前 ${env.GIT_SHA}。")
                            }
                            echo "AI review gate clean sha=${env.GIT_FULL}"
                        }
                        if (requireAiReview && prMode && env.CD_TRACK == 'prod' && env.SKIP_DEPLOY != 'true') {
                            def gate = prAiGate(repo, credentialsId, prNumber, env.GIT_FULL)
                            if (gate != 'clean') {
                                error("PR #${prNumber} 不构建：${aiGateReason(gate)}。需要 auto-ci 对当前 head 给出 No findings。当前 ${env.GIT_SHA}。")
                            }
                            echo "AI review gate clean (PR #${prNumber}) sha=${env.GIT_FULL}"
                        }

                        def verifyOnly = params['VERIFY_ONLY']?.toString() == 'true'
                        if (verifyOnly) {
                            env.SKIP_DEPLOY = 'true'
                            echo 'VERIFY_ONLY=true, skip deploy (tests still run)'
                        }

                        // FLOW_TEST=true：跳过单测，只跑 CD 状态流转（本地验收用）
                        def flowTest = params['FLOW_TEST']?.toString() == 'true'
                        if (flowTest) {
                            env.RUN_TEST = 'false'
                            echo 'FLOW_TEST=true, skip unit tests (CD flow only)'
                        }

                        goVerify(
                            checkout: false,
                            checkMigrations: checkMigrations && !flowTest,
                            test: env.RUN_TEST != 'false',
                            image: resolved.image,
                            testCmd: resolved.testCmd,
                            env: resolved.env
                        )

                        if (env.SKIP_DEPLOY != 'true') {
                            writeFile file: 'artifact.txt', text: """sha=${env.GIT_SHA}
full=${env.GIT_FULL}
author=${env.GIT_AUTHOR}
branch=${env.CD_BRANCH}
track=${env.CD_TRACK}
testTarget=${env.CD_TEST_TARGET}
prodTarget=${env.CD_PROD_TARGET}
imageTag=${env.GIT_SHA}
build=${env.BUILD_NUMBER}
"""
                            archiveArtifacts artifacts: 'artifact.txt'
                            echo "发布候选 ${env.GIT_SHA} track=${env.CD_TRACK} test=${env.CD_TEST_TARGET} prod=${env.CD_PROD_TARGET}"
                        }
                        env.CD_VERIFY_OK = 'true'
                    }
                }
            }

            // —— 测试分支：自动部署测试服 ——
            stage('自动部署测试服') {
                when {
                    expression {
                        return env.SKIP_DEPLOY != 'true' &&
                            env.CD_VERIFY_OK == 'true' &&
                            env.CD_TRACK == 'test'
                    }
                }
                agent { label deployLabel }
                options { timeout(time: 45, unit: 'MINUTES') }
                steps {
                    script {
                        env.CD_DEPLOY_TARGET = env.CD_TEST_TARGET
                        env.CD_ENV_LABEL = '测试'
                        runDeploy(deployHost, projectName, apifoxCredential, dingtalkCredential, registryCredential, false)
                        currentBuild.displayName = "#${env.BUILD_NUMBER} 自动测试部署 ${env.GIT_SHA}"
                        currentBuild.description = "test 自动部署 ${env.CD_TEST_TARGET}｜作者 ${env.GIT_AUTHOR}：${env.GIT_SUBJECT}"
                        notifyDingCard(dingtalkCredential, projectName, [
                            result  : 'success',
                            envName : '测试服',
                            headline: '测试服已自动部署，验证已通过',
                            who     : displayOr(env.GIT_AUTHOR, '自动'),
                            whoLabel: '提交人',
                            rows    : [
                                ['目标', env.CD_TEST_TARGET],
                                ['分支', env.CD_BRANCH],
                                ['合并人', displayOr(env.GIT_MERGER)],
                                ['版本', shortSha()],
                                ['说明', env.GIT_SUBJECT],
                            ],
                            tip     : '测试 PR 经 AI 审核无问题后自动合并并部署，无需点审批。',
                            atKeys  : prSubmitter(),
                        ])
                    }
                }
            }

            // —— PR 模式：验完先通知，等开发点「发布到测试服」才合并 ——
            stage('通知待测发') {
                when {
                    expression {
                        return env.SKIP_DEPLOY != 'true' &&
                            env.CD_VERIFY_OK == 'true' &&
                            env.CD_TRACK == 'prod' &&
                            env.CD_PR_MODE == 'true'
                    }
                }
                agent { label deployLabel }
                steps {
                    script {
                        notifyDingCard(dingtalkCredential, projectName, [
                            result  : 'success',
                            envName : '代码验证',
                            headline: 'PR 验证通过，等待发布到测试服',
                            who     : displayOr(env.GIT_AUTHOR, '未知'),
                            whoLabel: '提交人',
                            rows    : [
                                ['PR', "#${env.CD_PR_NUMBER}"],
                                ['验证版本', shortSha()],
                                ['下一步', '点「发布到测试服」才会合并进 ' + prodBranch],
                                ['测试服', env.CD_TEST_TARGET],
                                ['说明', env.GIT_SUBJECT],
                            ],
                            tip     : '验证的是 PR 代码。点按钮后 Jenkins 才合并到 ' + prodBranch + '，并对合并结果复验一次再部署。',
                            atKeys  : prSubmitter(),
                        ])
                    }
                }
            }

            stage('审批测发') {
                when {
                    expression {
                        return env.SKIP_DEPLOY != 'true' &&
                            env.CD_VERIFY_OK == 'true' &&
                            env.CD_TRACK == 'prod' &&
                            env.CD_PR_MODE == 'true'
                    }
                }
                agent none
                steps {
                    script {
                        def allowed = permittedReleasers()
                        if (!allowed) {
                            error('没有可发布测试服的账号。请先在任务「项目成员」里授予测试环境发布权限。')
                        }
                        def msg = "PR #${env.CD_PR_NUMBER} 已验证通过（${env.GIT_SHA}）。\n点「发布到测试服」会：合并 PR 到 ${prodBranch} → 对合并结果复验 → 部署测试服 ${env.CD_TEST_TARGET}。\n代码作者：${displayOr(env.GIT_AUTHOR, '未知')}\n说明：${env.GIT_SUBJECT}\n有测试环境发布权限的人可点。不需要请 Abort。"
                        def approver = timeout(time: testApprovalHours, unit: 'HOURS') {
                            input message: msg,
                                  ok: '发布到测试服',
                                  submitter: allowed,
                                  submitterParameter: 'TEST_APPROVER'
                        }
                        env.CD_TEST_APPROVER_ID = approver?.toString() ?: ''
                        env.CD_TEST_APPROVER = displayOr(env.CD_TEST_APPROVER_ID, '未知')
                        currentBuild.displayName = "#${env.BUILD_NUMBER} ${env.CD_TEST_APPROVER} 测发 ${env.GIT_SHA}"
                        currentBuild.description = "PR #${env.CD_PR_NUMBER}｜测发 ${env.CD_TEST_APPROVER}｜作者 ${displayOr(env.GIT_AUTHOR, '未知')}"
                    }
                }
            }

            stage('合并并复验') {
                when {
                    expression {
                        return env.SKIP_DEPLOY != 'true' &&
                            env.CD_VERIFY_OK == 'true' &&
                            env.CD_TRACK == 'prod' &&
                            env.CD_PR_MODE == 'true'
                    }
                }
                agent { label agentLabel }
                options { timeout(time: timeoutMin, unit: 'MINUTES') }
                steps {
                    script {
                        mergePrAndVerify(
                            repo: repo,
                            credentialsId: credentialsId,
                            projectName: projectName,
                            dingtalkCredential: dingtalkCredential,
                            prNumber: env.CD_PR_NUMBER,
                            prodBranch: prodBranch,
                            image: resolved.image,
                            testCmd: resolved.testCmd,
                            envVars: resolved.env,
                            doVerify: verifyMergedResult
                        )
                    }
                }
            }

            // —— 正式分支：验证通过即自动部署测试服，验收后只在正式前点一次审批 ——
            stage('部署测试服') {
                when {
                    expression {
                        return env.SKIP_DEPLOY != 'true' &&
                            env.CD_VERIFY_OK == 'true' &&
                            env.CD_TRACK == 'prod'
                    }
                }
                agent { label deployLabel }
                options { timeout(time: 45, unit: 'MINUTES') }
                steps {
                    script {
                        env.CD_DEPLOY_TARGET = env.CD_TEST_TARGET
                        env.CD_ENV_LABEL = '测试'
                        runDeploy(deployHost, projectName, apifoxCredential, dingtalkCredential, registryCredential, false)
                        env.CD_TEST_DEPLOYED = 'true'
                        notifyDingCard(dingtalkCredential, projectName, [
                            result  : 'success',
                            envName : '测试服',
                            headline: '测试服部署成功，请验收',
                            who     : displayOr(env.GIT_MERGER) ?: displayOr(env.GIT_AUTHOR, '未知'),
                            whoLabel: env.GIT_MERGER ? '合并人' : '提交人',
                            rows    : [
                                ['目标', env.CD_TEST_TARGET],
                                ['下一目标', "正式服 ${env.CD_PROD_TARGET}"],
                                ['分支', env.CD_BRANCH],
                                ['提交人', displayOr(env.GIT_AUTHOR)],
                                ['版本', shortSha()],
                                ['说明', env.GIT_SUBJECT],
                            ],
                            tip     : '测试服已部署。验收没问题后，到 Jenkins 点一次「发布正式服」。',
                            atKeys  : prSubmitter(),
                        ])
                    }
                }
            }

            stage('审批正式') {
                when {
                    expression {
                        return env.SKIP_DEPLOY != 'true' &&
                            env.CD_VERIFY_OK == 'true' &&
                            env.CD_TRACK == 'prod' &&
                            env.CD_TEST_DEPLOYED == 'true'
                    }
                }
                agent none
                steps {
                    script {
                        def mergerLine = env.GIT_MERGER ? "\n合并人：${displayOr(env.GIT_MERGER)}" : ''
                        def allowed = permittedProdReleasers()
                        if (!allowed) {
                            error('没有可批准正式发布的账号。请在任务权限里单独授予「正式环境发布」，测试环境发布权限不算。')
                        }
                        def msg = "确认把 ${env.GIT_SHA}（${env.CD_BRANCH}）发布到正式环境 ${env.CD_PROD_TARGET}？\n测试服已自动部署并等待验收，这一步是唯一的人工卡点。\n代码作者：${displayOr(env.GIT_AUTHOR, '未知')}${mergerLine}\n说明：${env.GIT_SUBJECT}\n只有正式环境发布权限的人可点。点下去会记下这个人的名字。失败只回滚镜像，库表迁移不自动回退。不需要请 Abort。"
                        def approver = timeout(time: prodApprovalHours, unit: 'HOURS') {
                            input message: msg,
                                  ok: '发布正式服',
                                  submitter: allowed,
                                  submitterParameter: 'PROD_APPROVER'
                        }
                        env.CD_PROD_APPROVER_ID = approver?.toString() ?: ''
                        env.CD_PROD_APPROVER = displayOr(env.CD_PROD_APPROVER_ID, '未知')
                        def approvedAt = new Date().format('yyyy-MM-dd HH:mm', TimeZone.getTimeZone('Asia/Shanghai'))
                        currentBuild.displayName = "#${env.BUILD_NUMBER} ${env.CD_PROD_APPROVER} ${approvedAt} 正式发布"
                        currentBuild.description = "测发自动 / 正式 ${env.CD_PROD_APPROVER}｜作者 ${displayOr(env.GIT_AUTHOR, '未知')}：${env.GIT_SUBJECT}"
                    }
                }
            }

            stage('部署正式服') {
                when {
                    expression {
                        return env.SKIP_DEPLOY != 'true' &&
                            env.CD_VERIFY_OK == 'true' &&
                            env.CD_TRACK == 'prod' &&
                            env.CD_TEST_DEPLOYED == 'true'
                    }
                }
                agent { label deployLabel }
                options { timeout(time: 45, unit: 'MINUTES') }
                steps {
                    script {
                        env.CD_DEPLOY_TARGET = env.CD_PROD_TARGET
                        env.CD_ENV_LABEL = '正式'
                        sh """
                            set -euo pipefail
                            baselinedir="\$HOME/cd-baselines/${projectName}"
                            mkdir -p "\$baselinedir"
                            cur="\$baselinedir/current-image.txt"
                            if [ -f "\$cur" ]; then
                              echo "previous baseline: \$(cat "\$cur")"
                              cp "\$cur" "\$baselinedir/previous-image.txt"
                            else
                              echo "首次正式路径：尚无历史标签，以本次发布后的镜像作为后续回退基线起点"
                            fi
                            echo "${env.GIT_SHA}" > "\$baselinedir/pending-image.txt"
                        """
                        runDeploy(deployHost, projectName, apifoxCredential, dingtalkCredential, registryCredential, true)
                        sh """
                            set -euo pipefail
                            baselinedir="\$HOME/cd-baselines/${projectName}"
                            mkdir -p "\$baselinedir"
                            echo "${env.GIT_SHA}" > "\$baselinedir/current-image.txt"
                            echo "baseline updated to ${env.GIT_SHA}"
                        """
                        notifyDingCard(dingtalkCredential, projectName, [
                            result  : 'success',
                            envName : '正式服',
                            headline: '正式服部署成功',
                            who     : displayOr(env.CD_PROD_APPROVER, '未知'),
                            whoLabel: '发布人',
                            rows    : [
                                ['目标', env.CD_PROD_TARGET],
                                ['分支', env.CD_BRANCH],
                                ['合并人', displayOr(env.GIT_MERGER)],
                                ['提交人', displayOr(env.GIT_AUTHOR)],
                                ['版本', shortSha()],
                                ['说明', env.GIT_SUBJECT],
                            ],
                            tip     : '正式发布完成。',
                            atKeys  : prSubmitter(),
                        ])
                    }
                }
            }
        }
        post {
            success {
                script {
                    if (env.SKIP_DEPLOY == 'true') {
                        echo "CD SUCCESS docs/verify-only skip deploy sha=${env.GIT_SHA}"
                    } else {
                        echo "CD SUCCESS track=${env.CD_TRACK} sha=${env.GIT_SHA} test=${env.CD_TEST_TARGET} prod=${env.CD_PROD_TARGET}"
                    }
                }
            }
            failure {
                script {
                    echo "CD FAILED sha=${env.GIT_SHA} track=${env.CD_TRACK}"
                    node(deployLabel) {
                        def envName = env.CD_ENV_LABEL == '正式' ? '正式服' : (env.CD_ENV_LABEL == '测试' ? '测试服' : '验证')
                        def publisher = displayOr(env.CD_PROD_APPROVER) ?: displayOr(env.GIT_MERGER) ?: displayOr(env.GIT_AUTHOR) ?: displayOr(env.STARTER, '未知')
                        try {
                            notifyDingCard(dingtalkCredential, projectName, [
                                result  : 'fail',
                                envName : envName,
                                headline: envName == '验证' ? '验证失败，还没有部署' : "${envName}部署失败",
                                who     : publisher,
                                whoLabel: env.CD_PROD_APPROVER ? '发布人' : '提交人',
                                rows    : [
                                    ['分支', env.CD_BRANCH ?: env.GIT_BRANCH_NAME ?: ''],
                                    ['提交人', displayOr(env.GIT_AUTHOR)],
                                    ['合并人', displayOr(env.GIT_MERGER)],
                                    ['正式发布', displayOr(env.CD_PROD_APPROVER)],
                                    ['版本', shortSha()],
                                    ['说明', env.GIT_SUBJECT],
                                ],
                                tip     : '镜像会回滚。数据库迁移不会自动撤销。',
                                atKeys  : prSubmitter(),
                            ])
                        } catch (err) {
                            echo "dingtalk failure notify skipped: ${err}"
                        }
                    }
                }
            }
            aborted {
                script {
                    if (env.SKIP_DEPLOY == 'true') {
                        return
                    }
                    node(deployLabel) {
                        def phase = env.CD_TEST_DEPLOYED == 'true' ? '正式发布' : '部署'
                        def envName = env.CD_ENV_LABEL == '正式' ? '正式服' : '测试服'
                        try {
                            notifyDingCard(dingtalkCredential, projectName, [
                                result  : 'cancel',
                                envName : envName,
                                headline: "已取消，停在${phase}，没有继续发布",
                                who     : displayOr(env.STARTER, 'GitHub/系统'),
                                whoLabel: '发起人',
                                rows    : [
                                    ['分支', env.CD_BRANCH ?: ''],
                                    ['合并人', displayOr(env.GIT_MERGER)],
                                    ['提交人', displayOr(env.GIT_AUTHOR)],
                                    ['版本', shortSha()],
                                    ['说明', env.GIT_SUBJECT],
                                ],
                                tip     : '这次没有发布。需要的话重新跑流水线。',
                                atKeys  : prSubmitter(),
                            ])
                        } catch (err) {
                            echo "dingtalk abort notify skipped: ${err}"
                        }
                    }
                }
            }
        }
    }
}

/**
 * test 分支门禁：当前 SHA 必须是合入 test 的 PR 的 merge commit，
 * 且该 PR head 上最新的 auto-ci 结论是「No findings.」。
 * 返回 clean / direct / no-review / issues / unknown / lookup-failed。
 */
def testAiGate(String repo, String credentialsId, String fullSha, String testBranch) {
    def slug = githubSlug(repo)
    if (!slug || !fullSha) {
        return 'lookup-failed'
    }
    def verdict = 'lookup-failed'
    withCredentials([usernamePassword(credentialsId: credentialsId, usernameVariable: 'GH_USER', passwordVariable: 'GH_TOKEN')]) {
        try {
            verdict = lookupAiVerdict(slug, fullSha, testBranch, env.GH_TOKEN)
        } catch (Throwable ignored) {
            verdict = 'lookup-failed'
        }
    }
    return verdict ?: 'lookup-failed'
}

@NonCPS
def lookupAiVerdict(String slug, String fullSha, String testBranch, String token) {
    def pulls = ghGet("/repos/${slug}/commits/${fullSha}/pulls", token)
    if (!(pulls instanceof List)) {
        return 'lookup-failed'
    }
    def pr = null
    for (def item : pulls) {
        def base = item?.base?.ref?.toString()
        def mergeSha = item?.merge_commit_sha?.toString()
        if (base == testBranch && item?.merged_at && mergeSha == fullSha) {
            pr = item
            break
        }
    }
    if (pr == null) {
        return 'direct'
    }
    def head = pr?.head?.sha?.toString() ?: ''
    def reviews = ghGet("/repos/${slug}/pulls/${pr.number}/reviews?per_page=100", token)
    if (!(reviews instanceof List)) {
        return 'lookup-failed'
    }
    def latest = null
    for (def review : reviews) {
        if (review?.user?.login?.toString() != 'adquanta-auto-ci[bot]') {
            continue
        }
        if (review?.commit_id?.toString() != head) {
            continue
        }
        def at = review?.submitted_at?.toString() ?: ''
        if (latest == null || at > (latest?.submitted_at?.toString() ?: '')) {
            latest = review
        }
    }
    if (latest == null) {
        return 'no-review'
    }
    return aiVerdictText(latest?.body?.toString())
}

@NonCPS
def aiVerdictText(String body) {
    def text = (body ?: '').replaceAll(/(?s)<!--.*?-->/, '')
    def matcher = (text =~ /(?m)^##[ \t]*Codex Review[ \t]*\r?\n+[ \t]*(No findings\.|Found[ \t].*)$/)
    if (!matcher.find()) {
        return 'unknown'
    }
    def line = matcher.group(1).trim()
    return line == 'No findings.' ? 'clean' : 'issues'
}

@NonCPS
def ghGet(String path, String token) {
    Throwable last = null
    for (int attempt = 0; attempt < 3; attempt++) {
        java.net.HttpURLConnection conn = null
        try {
            def url = new URL('https://api.github.com' + path)
            conn = (java.net.HttpURLConnection) url.openConnection(gateProxy())
            conn.setRequestMethod('GET')
            conn.setConnectTimeout(20000)
            conn.setReadTimeout(40000)
            conn.setInstanceFollowRedirects(false)
            conn.setRequestProperty('Authorization', 'token ' + token)
            conn.setRequestProperty('Accept', 'application/vnd.github+json')
            conn.setRequestProperty('X-GitHub-Api-Version', '2022-11-28')
            conn.setRequestProperty('User-Agent', 'jenkins-test-ai-gate')
            def code = conn.responseCode
            def stream = (code >= 200 && code < 300) ? conn.inputStream : conn.errorStream
            def body = stream == null ? '' : stream.getText('UTF-8')
            if (code < 200 || code >= 300) {
                last = new IOException("github http ${code}")
            } else {
                return new groovy.json.JsonSlurper().parseText(body)
            }
        } catch (Throwable t) {
            last = t
        } finally {
            try {
                conn?.disconnect()
            } catch (Throwable ignored) {
            }
        }
        try {
            Thread.sleep(1000)
        } catch (InterruptedException ignored) {
        }
    }
    throw last ?: new IOException('github')
}

@NonCPS
def gateProxy() {
    def raw = System.getenv('HTTPS_PROXY') ?: System.getenv('https_proxy') ?: System.getenv('HTTP_PROXY') ?: 'http://10.0.30.155:17887'
    def uri = new URI(raw)
    if (!uri.host || uri.port < 0) {
        return java.net.Proxy.NO_PROXY
    }
    return new java.net.Proxy(java.net.Proxy.Type.HTTP, new java.net.InetSocketAddress(uri.host, uri.port))
}

def aiGateReason(String code) {
    switch (code) {
        case 'direct':
            return '这不是合入目标分支的 PR，直接推送不会构建'
        case 'no-review':
            return '还没有针对这次改动的 AI 审核'
        case 'issues':
            return 'AI 审核还有问题'
        case 'unknown':
            return '认不出 AI 审核结论'
        case 'sha-mismatch':
            return 'AI 结论不是针对当前这次提交'
        default:
            return '暂时查不到 AI 审核结论'
    }
}

/**
 * PR 模式门禁：PR head 上最新的 auto-ci 结论必须是「No findings.」，
 * 且该结论的 commit 必须就是本次验证的 sha。
 */
def prAiGate(String repo, String credentialsId, String prNumber, String fullSha) {
    def slug = githubSlug(repo)
    if (!slug || !fullSha || !prNumber) {
        return 'lookup-failed'
    }
    def verdict = 'lookup-failed'
    withCredentials([usernamePassword(credentialsId: credentialsId, usernameVariable: 'GH_USER', passwordVariable: 'GH_TOKEN')]) {
        try {
            verdict = lookupPrAiVerdict(slug, prNumber, fullSha, env.GH_TOKEN)
        } catch (Throwable ignored) {
            verdict = 'lookup-failed'
        }
    }
    return verdict ?: 'lookup-failed'
}

@NonCPS
def lookupPrAiVerdict(String slug, String prNumber, String fullSha, String token) {
    def reviews = ghGet("/repos/${slug}/pulls/${prNumber}/reviews?per_page=100", token)
    if (!(reviews instanceof List)) {
        return 'lookup-failed'
    }
    def latest = null
    for (def review : reviews) {
        if (review?.user?.login?.toString() != 'adquanta-auto-ci[bot]') {
            continue
        }
        def at = review?.submitted_at?.toString() ?: ''
        if (latest == null || at > (latest?.submitted_at?.toString() ?: '')) {
            latest = review
        }
    }
    if (latest == null) {
        return 'no-review'
    }
    if ((latest?.commit_id?.toString() ?: '') != fullSha) {
        return 'sha-mismatch'
    }
    return aiVerdictText(latest?.body?.toString())
}

/**
 * 方案 A：点「发布到测试服」后由 Jenkins 合并 PR，并对合并结果复验。
 * 让「验证过的」和「真正部署的」是同一份代码，避免 PR 与 master 分叉带来的差异。
 */
def mergePrAndVerify(Map args) {
    def merged = mergePullRequest(args.repo, args.credentialsId, (args.prNumber ?: '').toString(), (args.prodBranch ?: 'master').toString())
    if (merged.ok != true) {
        def reason = (merged.reason ?: 'unknown').toString()
        notifyDingCard(args.dingtalkCredential, args.projectName, [
            result  : 'fail',
            envName : '合并',
            headline: '合并到 ' + args.prodBranch + ' 失败，未部署',
            who     : displayOr(env.CD_TEST_APPROVER, '未知'),
            whoLabel: '测发审批人',
            rows    : [
                ['PR', "#${args.prNumber}"],
                ['分支', args.prodBranch],
                ['原因', reason],
                ['版本', shortSha()],
            ],
            tip     : '请到 GitHub 看 PR 是否有冲突，处理后可重新构建。',
            atKeys  : prSubmitter(),
        ])
        error("合并 PR #${args.prNumber} 到 ${args.prodBranch} 失败：${reason}")
    }

    env.CD_MERGE_SHA = (merged.sha ?: '').toString()
    echo "merged PR #${args.prNumber} -> ${args.prodBranch} commit=${env.CD_MERGE_SHA}"

    if (args.doVerify != false && env.CD_MERGE_SHA) {
        goCheckout(
            repo: args.repo,
            credentialsId: args.credentialsId,
            branch: args.prodBranch,
            headSha: env.CD_MERGE_SHA
        )
        if ((env.GIT_FULL ?: '') != env.CD_MERGE_SHA) {
            error("复验检出异常：期望 ${env.CD_MERGE_SHA}，实际 ${env.GIT_FULL}")
        }
        echo "复验合并结果 sha=${env.GIT_SHA}（PR 验的是 ${(env.CD_PR_VERIFIED_SHA ?: '').take(7)}，二者不同属正常）"
        goVerify(
            checkout: false,
            checkMigrations: false,
            test: true,
            image: args.image,
            testCmd: args.testCmd,
            env: args.envVars
        )
        currentBuild.description = "PR #${args.prNumber} 已合并 ${env.GIT_SHA}｜测发 ${displayOr(env.CD_TEST_APPROVER, '未知')}｜复验通过"
    } else {
        echo '跳过合并后复验（verifyMergedResult=false 或无 merge sha）'
    }
    env.CD_MERGED_VERIFY_OK = 'true'
}

def mergePullRequest(String repo, String credentialsId, String prNumber, String prodBranch) {
    def slug = githubSlug(repo)
    if (!slug || !prNumber) {
        return [ok: false, reason: 'repo-or-pr-missing']
    }
    def result = [ok: false, reason: 'not-run']
    withCredentials([usernamePassword(credentialsId: credentialsId, usernameVariable: 'GH_USER', passwordVariable: 'GH_TOKEN')]) {
        try {
            result = doMergePr(slug, prNumber, prodBranch, env.GH_TOKEN)
        } catch (Throwable t) {
            result = [ok: false, reason: t.class.simpleName]
        }
    }
    return result
}

@NonCPS
def doMergePr(String slug, String prNumber, String prodBranch, String token) {
    def pr = ghObj("/repos/${slug}/pulls/${prNumber}", token)
    if (pr == null) {
        return [ok: false, reason: 'pr-lookup-failed']
    }
    if (pr.merged_at) {
        return [ok: true, sha: (pr.merge_commit_sha ?: '').toString()]
    }
    if ((pr.state ?: '').toString() != 'open') {
        return [ok: false, reason: "PR 状态 ${pr.state}"]
    }
    if (pr.draft == true) {
        return [ok: false, reason: 'PR 仍是 draft']
    }
    def base = (pr?.base?.ref ?: '').toString()
    if (base != prodBranch) {
        return [ok: false, reason: "目标分支是 ${base}，不是 ${prodBranch}"]
    }
    def res = ghCall('PUT', "/repos/${slug}/pulls/${prNumber}/merge", token,
        groovy.json.JsonOutput.toJson([merge_method: 'squash']))
    if (res.code == '200' && res.parsed?.merged == true) {
        return [ok: true, sha: (res.parsed?.sha ?: '').toString()]
    }
    def again = ghObj("/repos/${slug}/pulls/${prNumber}", token)
    if (again?.merged_at) {
        return [ok: true, sha: (again.merge_commit_sha ?: '').toString()]
    }
    def why = (res.parsed?.message ?: res.body ?: res.code ?: '').toString().take(160)
    return [ok: false, reason: why ?: ('http ' + (res.code ?: '?'))]
}

@NonCPS
def ghObj(String path, String token) {
    def res = ghCall('GET', path, token, null)
    return (res.code == '200' && res.parsed instanceof Map) ? (res.parsed as Map) : null
}

@NonCPS
def ghCall(String method, String path, String token, String jsonBody) {
    java.net.HttpURLConnection conn = null
    try {
        def url = new URL('https://api.github.com' + path)
        conn = (java.net.HttpURLConnection) url.openConnection(gateProxy())
        conn.setRequestMethod(method)
        conn.setConnectTimeout(20000)
        conn.setReadTimeout(60000)
        conn.setInstanceFollowRedirects(false)
        conn.setRequestProperty('Authorization', 'token ' + token)
        conn.setRequestProperty('Accept', 'application/vnd.github+json')
        conn.setRequestProperty('X-GitHub-Api-Version', '2022-11-28')
        conn.setRequestProperty('User-Agent', 'jenkins-go-cd')
        if (jsonBody != null) {
            conn.doOutput = true
            conn.setRequestProperty('Content-Type', 'application/json; charset=utf-8')
            conn.outputStream.withWriter('UTF-8') { it.write(jsonBody) }
        }
        def code = conn.responseCode.toString()
        def stream = (conn.responseCode >= 200 && conn.responseCode < 300) ? conn.inputStream : conn.errorStream
        def body = stream == null ? '' : stream.getText('UTF-8')
        def parsed = null
        try {
            if (body) {
                parsed = new groovy.json.JsonSlurper().parseText(body)
            }
        } catch (Throwable ignored) {
        }
        return [code: code, parsed: parsed, body: body]
    } catch (Throwable t) {
        return [code: '0', parsed: null, body: t.class.simpleName]
    } finally {
        try {
            conn?.disconnect()
        } catch (Throwable ignored) {
        }
    }
}

def githubSlug(String repo) {
    def matcher = (repo ?: '') =~ /github\.com[:\/]([^\/\s]+)\/([^\/\s]+?)(?:\.git)?$/
    if (!matcher.find()) {
        return ''
    }
    return matcher.group(1) + '/' + matcher.group(2)
}

def runDeploy(String deployHost, String projectName, String apifoxCredential, String dingtalkCredential, String registryCredential, boolean isProd) {
    env.DEPLOY_HOST = deployHost
    env.CD_OPS_CMD = isProd ? 'deploy-prod' : 'deploy'
    echo "runDeploy project=${projectName} isProd=${isProd} cmd=${env.CD_OPS_CMD} target=${env.CD_DEPLOY_TARGET} host=${deployHost}"
    withCredentials([
        string(credentialsId: apifoxCredential, variable: 'APIFOX_TOKEN'),
        string(credentialsId: dingtalkCredential, variable: 'DINGTALK_WEBHOOK'),
        usernamePassword(credentialsId: registryCredential, usernameVariable: 'REGISTRY_USER', passwordVariable: 'REGISTRY_PASSWORD')
    ]) {
        // 单引号 sh：避免 Groovy 解析 bash 的 ${VAR:-}
        // test → jenkins-ops deploy；prod → deploy-prod（155 跳板 SSH 到 deploy@prod:8722）
        sh '''
            set +x
            set -euo pipefail
            echo "deploy track=$CD_TRACK cmd=$CD_OPS_CMD target=$CD_DEPLOY_TARGET sha=$GIT_SHA host=$DEPLOY_HOST"
            umask 077
            envfile=$(mktemp)
            trap 'rm -f "$envfile"' EXIT
            # 只传 jenkins-ops 白名单字段（多传会 rejected field）
            printf 'GIT_SHA=%s
GIT_FULL=%s
APIFOX_TOKEN=%s
DINGTALK_WEBHOOK=%s
REGISTRY_USER=%s
REGISTRY_PASSWORD=%s
BUILD_URL=%s
' \
              "$GIT_SHA" "$GIT_FULL" "${APIFOX_TOKEN:-}" "$DINGTALK_WEBHOOK" "$REGISTRY_USER" "$REGISTRY_PASSWORD" "${BUILD_URL:-}" > "$envfile"
            ssh -i /home/jenkins/agent/ops-key \
              -o IdentitiesOnly=yes \
              -o StrictHostKeyChecking=yes \
              -o UserKnownHostsFile=/home/jenkins/agent/ops-known_hosts \
              "jenkins-ops@${DEPLOY_HOST}" "$CD_OPS_CMD" < "$envfile"
        '''
    }
}

/** 代码发布卡片。版式在 dingCard 里，这里只补上项目名和凭证。 */
def notifyDingCard(String credentialId, String projectName, Map opts) {
    def card = [:]
    card.putAll(opts ?: [:])
    card.credentialId = credentialId
    card.project = projectName
    dingCard(card)
}

/** 只提醒提交这个改动的开发。合并人、审批人不艾特。 */
def prSubmitter() {
    def author = (env.GIT_AUTHOR ?: '').toString().trim()
    if (!author || author.contains('github-actions')) {
        return []
    }
    return [author]
}

def shortSha() {
    def sha = (env.GIT_SHA ?: '').toString().trim()
    return sha ? sha.take(7) : ''
}

/** 展示用：优先显示名；空白则用 fallback。 */
def displayOr(Object raw, String fallback = '') {
    def s = sanitizeDisplay(raw?.toString())
    return s ?: fallback
}

/** 若是钉钉/OIDC 长 id，转成 Jenkins fullName；短名原样返回。 */
def sanitizeDisplay(String raw) {
    def t = raw?.toString()?.trim()
    if (!t) return ''
    if (t ==~ /(?i)^[0-9a-z_-]{20,}$/) {
        def shown = userDisplay(t)
        return (shown && shown != t) ? shown : ''
    }
    // "Frank Zeng" 等保留；若误传 id 混在名字里再兜底
    return t
}

/**
 * 解析 @ 对象：正文用 name，推送用 id。
 * admin / 系统账号：只有 name、无 id（无法钉钉推送，但仍可显示）。
 */
def resolveDingPeople(List keys) {
    def out = []
    def seen = [] as Set
    (keys ?: []).each { raw ->
        def person = dingPerson(raw?.toString())
        if (!person?.name && !person?.id) return
        def key = person.id ?: "name:${person.name}"
        if (seen.contains(key)) return
        seen << key
        out << person
    }
    return out
}

def dingPerson(String key) {
    def raw = key?.toString()?.trim()
    if (!raw || raw in ['GitHub/系统', '未知', 'SYSTEM', 'jenkins-bot', 'github-actions[bot]']) {
        return null
    }
    // 本地账号：可展示，不推送
    if (raw in ['admin'] || raw.equalsIgnoreCase('admin')) {
        return [id: null, name: 'admin']
    }
    // 已是 OIDC unionId → 显示名
    if (raw ==~ /(?i)^[0-9A-Za-z_-]{20,}$/) {
        def shown = userDisplay(raw)
        return [id: raw, name: (shown && shown != raw) ? shown : '']
    }
    try {
        def u = hudson.model.User.getById(raw, false)
        if (u == null) {
            def lower = raw.toLowerCase()
            def first = lower.split(/\s+/)[0]
            u = hudson.model.User.getAll().find { x ->
                def xid = (x?.id ?: '')
                def fn = (x?.fullName ?: '').toLowerCase()
                return xid == raw || fn == lower || fn == first || fn.startsWith(first) || lower.startsWith(fn)
            }
        }
        if (u != null) {
            def name = (u.getDisplayName() ?: u.fullName ?: raw).toString().trim()
            def id = (u.id ==~ /(?i)^[0-9A-Za-z_-]{20,}$/) ? u.id : null
            // admin 等
            if (u.id in ['admin', 'SYSTEM']) {
                return [id: null, name: name]
            }
            return [id: id, name: name]
        }
    } catch (Throwable ignored) {
    }
    // git 作者短名：只展示，尽量再匹配
    return [id: null, name: raw]
}

/** 拥有测试环境发布权限的账号。 */
def permittedReleasers() {
    return releaserList(env.TEST_RELEASERS)
}

/** 拥有正式环境发布权限的账号。测试发布权限不包含在内。 */
def permittedProdReleasers() {
    return releaserList(env.PROD_RELEASERS)
}

def releaserList(Object raw) {
    def text = (raw ?: '').toString().trim()
    def ids = text ? text.split(',').collect { it?.trim() }.findAll { it && it != 'null' } : []
    return ids.unique().join(',')
}

def firstText(Object... items) {
    for (def item : items) {
        def text = item?.toString()?.trim()
        if (text && text != 'null') {
            return text
        }
    }
    return ''
}

/** 钉钉 OIDC id → Jenkins 显示名（fullName，如 kerr）。绝不把原始 id 当标题。 */
def userDisplay(String id) {
    def raw = id?.toString()?.trim()
    if (!raw) {
        return ''
    }
    // 已经是人能看的短名（kerr、Frank Zeng），原样显示
    if (!(raw ==~ /(?i)^[0-9A-Za-z_-]{20,}$/)) {
        return raw
    }
    try {
        def u = hudson.model.User.getById(raw, false)
        if (u == null) {
            def lower = raw.toLowerCase()
            def prefix = lower.take(Math.min(12, lower.size()))
            u = hudson.model.User.getAll().find { x ->
                def xid = (x?.id ?: '').toLowerCase()
                def xfn = (x?.fullName ?: '').toLowerCase()
                return xid == lower || xid.startsWith(prefix) || xfn == lower
            }
        }
        def dn = (u?.getDisplayName() ?: u?.fullName ?: '').toString().trim()
        if (dn && dn != raw && !(dn ==~ /(?i)^[0-9a-z_-]{20,}$/)) {
            return dn
        }
    } catch (Throwable ignored) {
    }
    // 最后手段：扫 Jenkins users/*/config.xml 的 fullName（OIDC 目录名常带 hash）
    try {
        def home = jenkins.model.Jenkins.get().rootDir
        def usersDir = new File(home, 'users')
        if (usersDir.isDirectory()) {
            def lower = raw.toLowerCase()
            def prefix = lower.take(Math.min(12, lower.size()))
            for (def dir : usersDir.listFiles()) {
                if (dir == null || !dir.isDirectory()) continue
                def name = dir.name.toLowerCase()
                if (!(name.startsWith(prefix) || name.contains(prefix))) continue
                def cfg = new File(dir, 'config.xml')
                if (!cfg.isFile()) continue
                def text = cfg.getText('UTF-8')
                def m = (text =~ /<fullName>([^<]*)<\/fullName>/)
                if (m.find()) {
                    def fn = m.group(1)?.trim()
                    if (fn && !(fn ==~ /(?i)^[0-9A-Za-z_-]{20,}$/)) return fn
                }
            }
        }
    } catch (Throwable ignored) {
    }
    return ''
}
