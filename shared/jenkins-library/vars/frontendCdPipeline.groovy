// 前端静态站 CD 骨架（单任务）。发布流程和后端一致：
//   测试发布：获取发布版本 → AI 评审 → 构建验证 → 部署
//   生产发布：获取发布版本 → AI 评审 → 构建验证 → 发布审批 → 部署
//
// 前端没有独立的测试机部署步骤：测试环境 / 生产环境各用一份部署目标（对象存储 / Vercel），
// 生产环境在「构建验证」之后、「部署」之前走发布审批。
//
// 用法：
//   frontendCdPipeline(
//       projectName: 'activity-web',
//       repo: 'https://github.com/Ad-Quanta/activity-web.git',
//       prodBranch: 'master',
//       prodTarget: 'Volcengine TOS（ad-activity）',
//       provider: frontendStatic([...]),     // 或 frontendVercel([...])
//   )
//
// provider 是一个 Map：
//   fetch(c)     可选。默认：把 origin 的 CD_BRANCH 检出到 release/
//   verify(c)    可选。构建验证
//   deploy(c)    必填。部署；c.track = test | prod
//   check(c)     可选。结果校验
//   describe(c)  可选。返回部署目标说明（写进构建描述）
// 这些闭包都在 release/ 目录里执行。

def call(Map cfg) {
    def project = (cfg.projectName ?: '').toString().trim()
    if (!project) {
        error('frontendCdPipeline：缺少 projectName')
    }
    def provider = (cfg.provider instanceof Map) ? cfg.provider : [:]
    if (!provider.deploy) {
        error('frontendCdPipeline：provider 缺少 deploy')
    }
    def agentLabel = (cfg.label ?: 'build').toString()
    def repo = (cfg.repo ?: '').toString()
    def credentialsId = (cfg.credentialsId ?: 'github-token').toString()
    def testBranch = (cfg.testBranch ?: 'test').toString()
    def prodBranch = (cfg.prodBranch ?: 'master').toString()
    def prodTarget = (cfg.prodTarget ?: 'prod').toString()
    def approvalHours = (cfg.prodApprovalHours ?: 24) as int
    def dingtalkCredential = (cfg.dingtalkCredential ?: 'dingtalk-webhook').toString()
    def notify = !(cfg.notify == false || cfg.notify?.toString() == 'false')
    def keepBuilds = (cfg.keepBuilds ?: 20).toString()
    def enableProd = !(cfg.enableProd == false || cfg.enableProd?.toString() == 'false')
    env.CD_DINGTALK_CREDENTIAL = dingtalkCredential

    def envChoices = enableProd ? ['test', 'prod'] : ['test']
    def envHelp = enableProd
        ? "test=测试环境（${testBranch} 分支）；prod=生产环境（${prodBranch} 分支，需填写发布说明并经管理员发布审批）"
        : "test=测试环境（${testBranch} 分支）。本任务只发测试环境"
    opsAction.record(
        [project: project, envs: [:]],
        [
            repo         : repo,
            credentialsId: credentialsId,
            testBranch   : testBranch,
            prodBranch   : prodBranch,
            enableProd   : enableProd,
        ]
    )

    def refreshed = cdParamsGuard { properties([parameters([
        choice(name: 'ENV', choices: envChoices, description: envHelp),
        text(name: 'RELEASE_NOTE', defaultValue: '',
             description: '【生产环境必填】本次发布的功能变更、修复内容、影响范围及风险说明（不得为空或仅空白字符；测试环境无需填写）'),
        booleanParam(name: 'DRY_RUN', defaultValue: false,
             description: '【运维】演练：只检出并校验配置，不构建、不部署、不审批'),
    ])]) }
    if (refreshed) {
        return
    }

    def c = [cfg: cfg, project: project]

    pipeline {
        agent none
        options {
            timestamps()
            disableConcurrentBuilds()
            buildDiscarder(logRotator(numToKeepStr: keepBuilds))
            skipDefaultCheckout()
        }
        stages {
            stage('构建') {
                agent { label "${agentLabel}" }
                options { timeout(time: 30, unit: 'MINUTES') }
                stages {
                    stage('获取发布版本') {
                        steps {
                            script {
                                env.STARTER = opsAction.starterName()
                                def tr = cdResolveTrack(testBranch: testBranch, prodBranch: prodBranch, enableProd: enableProd,
                                                        env: params['ENV'], branch: (params['ENV'] == 'prod' ? prodBranch : testBranch))
                                if (tr.fatal) {
                                    error(tr.fatal)
                                }
                                env.CD_TRACK = tr.track
                                env.CD_BRANCH = tr.track == 'prod' ? prodBranch : testBranch
                                env.CD_ENV_LABEL = tr.track == 'prod' ? '正式' : '测试'
                                env.CD_PROD_TARGET = prodTarget
                                c.track = tr.track
                                def dryRun = params['DRY_RUN']?.toString() == 'true'
                                dir('release') {
                                    deleteDir()
                                    fetchSource(c, provider, repo, credentialsId)
                                    env.SOURCE_SHA = sh(returnStdout: true, script: 'git rev-parse HEAD').trim()
                                    env.GIT_FULL = env.SOURCE_SHA
                                    env.GIT_SHA = env.SOURCE_SHA.take(7)
                                    env.GIT_SUBJECT = sh(returnStdout: true, script: 'git show -s --format=%s "$SOURCE_SHA"').trim()
                                    env.GIT_AUTHOR = sh(returnStdout: true, script: 'git show -s --format=%an "$SOURCE_SHA"').trim()
                                }
                                if (tr.track == 'prod' && !dryRun) {
                                    prodApprovalGate.validateReleaseNote(
                                        project: project,
                                        target : prodTarget,
                                        branch : env.CD_BRANCH,
                                        version: env.GIT_SHA,
                                    )
                                }
                                cdStatus.update('构建中')
                                if (dryRun) {
                                    env.CD_DRY_RUN = 'true'
                                    echo "DRY_RUN：已检出 ${env.CD_BRANCH}@${env.GIT_SHA}，不构建、不部署、不审批"
                                }
                            }
                        }
                    }
                    stage('AI 评审') {
                        when { expression { return env.CD_DRY_RUN != 'true' } }
                        steps {
                            script {
                                dir('release') {
                                    wedataCiReviewGate(
                                        repositoryUrl: repo,
                                        commit: env.GIT_FULL,
                                        baseCommit: sh(script: 'git rev-parse HEAD^', returnStdout: true).trim(),
                                        environment: env.CD_TRACK,
                                        gitCredentialId: credentialsId,
                                    )
                                }
                            }
                        }
                    }
                    stage('构建验证') {
                        when { expression { return env.CD_DRY_RUN != 'true' } }
                        steps {
                            script {
                                dir('release') {
                                    if (provider.verify) {
                                        provider.verify.call(c)
                                    }
                                    // 构建产物交给部署节点
                                    def includes = (cfg.stashIncludes ?: 'dist/**').toString()
                                    stash name: "frontend-${env.BUILD_NUMBER}", includes: includes, allowEmpty: true
                                }
                                env.CD_VERIFY_OK = 'true'
                            }
                        }
                    }
                }
            }

            stage('发布审批') {
                when { expression { return env.CD_DRY_RUN != 'true' && env.CD_TRACK == 'prod' && env.CD_VERIFY_OK == 'true' } }
                agent none
                steps {
                    script {
                        cdStatus.update('待审批')
                        prodApprovalGate.require(
                            project     : project,
                            target      : prodTarget,
                            branch      : env.CD_BRANCH,
                            version     : env.GIT_SHA,
                            ok          : '批准发布',
                            timeoutHours: approvalHours,
                            timeoutMinutes: cfg.prodApprovalMinutes,
                            extraNotice : "仓库：${repo}\n作者：${env.GIT_AUTHOR ?: '未知'}\n提交说明：${env.GIT_SUBJECT ?: ''}",
                            footer      : '请确认测试环境已验收。',
                        )
                        cdStatus.update('部署中')
                    }
                }
            }

            stage('部署') {
                when {
                    beforeAgent true
                    beforeOptions true
                    expression { return env.CD_DRY_RUN != 'true' && env.CD_VERIFY_OK == 'true' }
                }
                agent { label "${agentLabel}" }
                options { timeout(time: 30, unit: 'MINUTES') }
                steps {
                    script {
                        if (env.CD_TRACK == 'prod') {
                            prodApprovalGate.assertApproved(project: project, sha: env.GIT_SHA, target: prodTarget,
                                                            deployStage: ['部署', '结果校验'])
                        } else {
                            cdStatus.update('部署中')
                        }
                        dir('release') {
                            deleteDir()
                            fetchSource(c, provider, repo, credentialsId)
                            unstash "frontend-${env.BUILD_NUMBER}"
                            provider.deploy.call(c)
                        }
                        env.CD_DEPLOYED = 'true'
                        if (env.CD_TRACK == 'prod') {
                            env.CD_PROD_DEPLOYED = 'true'
                        }
                        dir('release') {
                            if (provider.check) {
                                provider.check.call(c)
                            }
                        }
                        echo "VERIFY OK track=${env.CD_TRACK} sha=${env.GIT_SHA}"
                        if (env.CD_TRACK == 'prod' && env.CD_PROD_DEPLOYED == 'true' && env.CD_DRY_RUN != 'true') {
                            cdGitTag(
                                repo              : repo,
                                credentialsId     : credentialsId,
                                label             : agentLabel,
                                project           : project,
                                dingtalkCredential: dingtalkCredential,
                                reuseCurrentNode  : true,
                            )
                        }
                    }
                }
            }
        }
        post {
            success {
                script {
                    if (env.CD_DRY_RUN == 'true') {
                        currentBuild.description = "演练完成｜${env.CD_BRANCH ?: ''}｜${env.GIT_SHA ?: ''}"
                    } else if (env.CD_DEPLOYED == 'true') {
                        cdStatus.finish('success')
                        node(agentLabel) {
                            if (env.CD_TRACK == 'prod') {
                                prodApprovalGate.recordResult('SUCCESS', [project: project, archive: true])
                            }
                            if (notify) {
                                cdNotify(env.CD_TRACK == 'prod' ? 'prodDeployed' : 'testAuto', [credentialId: dingtalkCredential, project: project])
                            }
                        }
                    }
                }
            }
            unstable {
                script {
                    if (env.CD_DRY_RUN != 'true' && env.CD_DEPLOYED == 'true' && env.CD_RESULT_RECORDED != 'true') {
                        cdStatus.finish('unstable')
                        node(agentLabel) {
                            if (env.CD_TRACK == 'prod') {
                                prodApprovalGate.recordResult('UNSTABLE', [project: project, archive: true])
                            }
                            if (notify) {
                                cdNotify(env.CD_TRACK == 'prod' ? 'prodDeployed' : 'testAuto', [credentialId: dingtalkCredential, project: project])
                            }
                        }
                    }
                }
            }
            failure {
                script {
                    node(agentLabel) {
                        cdStatus.finish('failure')
                        if (env.CD_TRACK == 'prod') {
                            prodApprovalGate.recordResult('FAILURE', [project: project, archive: true])
                        }
                        if (notify) {
                            cdNotify('failure', [credentialId: dingtalkCredential, project: project])
                        }
                    }
                }
            }
            aborted {
                script {
                    node(agentLabel) {
                        cdStatus.finish('aborted')
                        if (env.CD_TRACK == 'prod') {
                            prodApprovalGate.recordResult('ABORTED', [project: project, archive: true])
                        }
                        if (notify) {
                            cdNotify('aborted', [credentialId: dingtalkCredential, project: project])
                        }
                    }
                }
            }
        }
    }
}

/** 检出到当前目录（release/）。provider.fetch 优先；默认取 origin 的 CD_BRANCH，再对齐到 SOURCE_SHA（部署节点重取时用）。 */
def fetchSource(Map c, Map provider, String repo, String credentialsId) {
    if (provider.fetch) {
        provider.fetch.call(c)
        return
    }
    withEnv(["REPO_URL=${repo}"]) {
        withCredentials([gitUsernamePassword(credentialsId: credentialsId, gitToolName: 'Default')]) {
            sh '''#!/bin/bash
set -euo pipefail
git init --quiet
git remote add origin "$REPO_URL"
git fetch --no-tags --depth=20 origin "refs/heads/$CD_BRANCH:refs/remotes/origin/$CD_BRANCH"
git checkout --quiet --detach "origin/$CD_BRANCH"
if [ -n "${SOURCE_SHA:-}" ] && [ "$(git rev-parse HEAD)" != "$SOURCE_SHA" ]; then
  git fetch --no-tags origin "$SOURCE_SHA" || true
  git checkout --quiet --detach "$SOURCE_SHA"
fi
'''
        }
    }
}
