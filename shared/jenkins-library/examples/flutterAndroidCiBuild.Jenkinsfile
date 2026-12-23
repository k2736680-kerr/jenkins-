// 构建并推送 Flutter Android CI 基础镜像到火山仓（不需要 worker SSH，在 Jenkins 上直接跑）。
// 使用线上 @master 共享库；生产环境（master）构建推送前须填写发布说明并经管理员审批。
@Library('jenkins-library@master') _

// 参数统一由 cdParams 生成；换新脚本后的第一次运行只刷新参数页（cdParamsGuard）。
if (cdParamsGuard { properties([parameters(cdParams(stack: 'go', testBranch: 'feat/flutter-cd', prodBranch: 'master', backup: false))]) }) { return }

def PROJECT_NAME = 'flutter-ci'
def REPO_URL = 'https://github.com/Ad-Quanta/jenkins-library.git'
def CRED_ID = 'github-token'
def REGISTRY_CRED = 'volcengine-registry'
def DINGTALK_CRED = 'dingtalk-webhook'

def envChoice = (params.ENV ?: 'test').toString().trim()
def reqBranch = (params.BRANCH && params.BRANCH != 'test') ? params.BRANCH.toString().trim() : (envChoice == 'prod' ? 'master' : 'feat/flutter-cd')
def forceBuild = (params.FORCE_BUILD == true || params.FORCE_BUILD?.toString() == 'true')

if (envChoice == 'prod' && reqBranch != 'master') {
    error("生产环境构建镜像只能选 master 分支（当前选择: ${reqBranch}）")
}

node('build') {
    env.STARTER = opsAction.starterName()
    env.CD_TRACK = envChoice
    env.CD_BRANCH = reqBranch
    env.CD_ENV_LABEL = (envChoice == 'prod') ? '生产环境' : '测试环境'
    env.CD_PROD_TARGET = '火山仓 Flutter CI 基础镜像'

    if (envChoice == 'prod') {
        prodApprovalGate.validateReleaseNote(
            project: PROJECT_NAME,
            target : env.CD_PROD_TARGET,
            branch : reqBranch,
        )
    }

    opsAction.record(
        [project: PROJECT_NAME, envs: [:]],
        [
            repo         : REPO_URL,
            credentialsId: CRED_ID,
            testBranch   : 'feat/flutter-cd',
            prodBranch   : 'master',
            enableProd   : true,
        ]
    )

    timestamps {
        try {
            stage('检出 jenkins-library') {
                goCheckout(repo: REPO_URL, credentialsId: CRED_ID, branch: reqBranch)
                currentBuild.displayName = "#${env.BUILD_NUMBER} ${reqBranch} ${env.GIT_SHA}"
            }

            if (params.DRY_RUN == true || params.DRY_RUN?.toString() == 'true') {
                echo 'DRY_RUN：只检出并校验仓库，不构建、不推送、不审批'
                currentBuild.description = "演练完成｜${reqBranch}｜${env.GIT_SHA ?: ''}"
                return
            }

            if (envChoice == 'prod') {
                stage('发布审批') {
                    prodApprovalGate.require(
                        project     : PROJECT_NAME,
                        target      : env.CD_PROD_TARGET,
                        branch      : reqBranch,
                        version     : env.GIT_SHA,
                        ok          : '批准发布',
                        timeoutHours: 24,
                        extraNotice : "作者：${env.GIT_AUTHOR ?: '未知'}\n提交说明：${env.GIT_SUBJECT ?: ''}",
                    )
                }
            }

            stage('构建并推送基础镜像') {
                if (envChoice == 'prod') {
                    prodApprovalGate.assertApproved(deployStage: '构建并推送基础镜像', project: PROJECT_NAME)
                }
                withCredentials([
                    usernamePassword(credentialsId: REGISTRY_CRED, usernameVariable: 'REGISTRY_USER', passwordVariable: 'REGISTRY_PASSWORD'),
                ]) {
                    withEnv([
                        "FORCE=${forceBuild ? '1' : '0'}",
                        "PUSH=1",
                    ]) {
                        sh '''#!/bin/bash
                            set -euo pipefail
                            bash resources/flutter-ci/build-base.sh
                        '''
                    }
                }
            }

            if (envChoice == 'prod') {
                prodApprovalGate.recordResult('SUCCESS', [project: PROJECT_NAME, archive: true])
            }
            def atWho = (env.GIT_AUTHOR && env.GIT_AUTHOR_IS_BOT != 'true') ? env.GIT_AUTHOR : env.STARTER
            dingCard([
                credentialId: DINGTALK_CRED,
                project     : PROJECT_NAME,
                result      : 'success',
                envName     : "${reqBranch}→基础镜像",
                headline    : "【Flutter CI 基础镜像】构建并推送成功",
                whoLabel    : '写代码',
                who         : env.GIT_AUTHOR ?: env.STARTER,
                rows        : [
                    ['点构建', env.STARTER],
                    ['分支', reqBranch],
                    ['版本', env.GIT_SHA],
                    ['说明', env.GIT_SUBJECT],
                ],
                atKeys      : atWho ? [atWho] : [],
            ])
        } catch (org.jenkinsci.plugins.workflow.steps.FlowInterruptedException e) {
            if (envChoice == 'prod') {
                try { prodApprovalGate.recordResult('ABORTED', [project: PROJECT_NAME, archive: true]) } catch (Throwable ignored) {}
            }
            try {
                dingCard([
                    credentialId: DINGTALK_CRED,
                    project     : PROJECT_NAME,
                    result      : 'cancel',
                    envName     : "${reqBranch}·已取消",
                    headline    : "【Flutter CI 基础镜像】已取消",
                    whoLabel    : '发起人',
                    who         : env.STARTER ?: '系统',
                    rows        : [['分支', reqBranch], ['版本', env.GIT_SHA]],
                    atKeys      : [],
                ])
            } catch (Throwable ignored) {}
            throw e
        } catch (Throwable t) {
            if (envChoice == 'prod') {
                try { prodApprovalGate.recordResult('FAILURE', [project: PROJECT_NAME, archive: true]) } catch (Throwable ignored) {}
            }
            try {
                def atWho = (env.GIT_AUTHOR && env.GIT_AUTHOR_IS_BOT != 'true') ? env.GIT_AUTHOR : env.STARTER
                dingCard([
                    credentialId: DINGTALK_CRED,
                    project     : PROJECT_NAME,
                    result      : 'fail',
                    envName     : "${reqBranch}·失败",
                    headline    : "【Flutter CI 基础镜像】构建或推送失败",
                    whoLabel    : '写代码',
                    who         : env.GIT_AUTHOR ?: (env.STARTER ?: '未知'),
                    rows        : [['点构建', env.STARTER], ['分支', reqBranch], ['版本', env.GIT_SHA]],
                    atKeys      : atWho ? [atWho] : [],
                ])
            } catch (Throwable ignored) {}
            throw t
        }
    }
}
