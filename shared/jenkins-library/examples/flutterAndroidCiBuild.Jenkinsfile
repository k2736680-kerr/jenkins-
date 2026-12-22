// 构建并推送 Flutter Android CI 基础镜像到火山仓（不需要 worker SSH，在 Jenkins 上直接跑）。
// 使用线上已有的 @master 共享库，不依赖 155 mirror 先拉新分支。
@Library('jenkins-library@master') _

properties([parameters(flutterParams(testBranch: 'feat/flutter-cd', prodBranch: 'master'))])

def PROJECT_NAME = 'flutter-ci'
def REPO_URL = 'https://github.com/Ad-Quanta/jenkins-library.git'
def CRED_ID = 'github-token'
def REGISTRY_CRED = 'volcengine-registry'
def DINGTALK_CRED = 'dingtalk-webhook'

def envChoice = (params.ENV ?: 'test').toString().trim()
def reqBranch = (params.BRANCH && params.BRANCH != 'test') ? params.BRANCH.toString().trim() : (envChoice == 'prod' ? 'master' : 'feat/flutter-cd')
def forceBuild = (params.FORCE_BUILD == true || params.FORCE_BUILD?.toString() == 'true')

if (envChoice == 'prod' && reqBranch != 'master') {
    error("正式构建镜像只能选 master 分支（当前选择: ${reqBranch}）")
}

node('build') {
    env.STARTER = opsAction.starterName()
    env.CD_TRACK = envChoice
    env.CD_BRANCH = reqBranch
    env.CD_ENV_LABEL = (envChoice == 'prod') ? '正式' : '测试'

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

            stage('构建并推送基础镜像') {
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
