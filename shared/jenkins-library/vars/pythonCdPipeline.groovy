// Python CI/CD（单任务）。骨架照抄 phpCdPipeline：验证 → 打镜像 → 部署测试服 → 审批 → 正式服 →（可选）备用服。
//
// CI：build 节点，dockerTest + pythonSettings（默认 uv sync + uv run unittest；Python 全链路 uv，禁止 conda）。
// CD：业务仓 docker/Dockerfile 打镜像推仓库，目标机只 pull + compose up（resources/deploy.sh），失败回滚上一版镜像。
//
// 业务仓约定：
//   docker/Dockerfile              ARG PYTHON_IMAGE；官方 uv + uv sync --frozen --no-dev；运行 .venv；不要把 .env 打进镜像
//   docker/docker-compose.yaml     占位符；INI .env volume；json-file 100m×3；不挂 logs
//   docker/health.txt              发布后验收清单（也可用 deploy.services）
//   docker/.dockerignore           权威 ignore（构建前拷到 context 根）
//
// migrate 默认 false（本项目无迁表）。

def call(Map cfg = [:]) {
    def repo = firstText(cfg.repo, env.REPO_URL)
    def credentialsId = firstText(cfg.credentialsId, env.CRED_ID, 'github-token')
    def agentLabel = firstText(cfg.label, 'build')
    def deployLabel = firstText(cfg.deployLabel, agentLabel)
    def timeoutMin = (cfg.timeoutMinutes ?: 40) as int
    def deployTimeoutMin = (cfg.deployTimeoutMinutes ?: 45) as int
    def dingtalkCredential = firstText(cfg.dingtalkCredential, 'dingtalk-webhook')
    def resolved = pythonSettings(cfg)
    def img = pythonImageSettings(cfg)
    def projectName = img.project
    def testBranch = firstText(cfg.testBranch, 'test')
    def prodBranch = firstText(cfg.prodBranch, 'master')
    def approvalHours = (cfg.prodApprovalHours ?: cfg.approvalHours ?: 24) as int
    def testApprovalHours = (cfg.testApprovalHours ?: cfg.approvalHours ?: 8) as int
    def testConfirm = (cfg.testConfirm == true || cfg.testConfirm?.toString() == 'true')
    def enableProd = (cfg.enableProd == true || cfg.enableProd?.toString() == 'true')
    def notify = !(cfg.notify == false || cfg.notify?.toString() == 'false')
    def stashName = "python-cd-assets-${env.BUILD_NUMBER}"

    // 固定动作（查看日志 / 健康检查 / 重启）：不进发布流程
    opsAction.record(img, cfg)
    if (opsAction.handles()) {
        opsAction.run(img, cfg + [deployLabel: deployLabel])
        return
    }

    pipeline {
        agent none
        options {
            timestamps()
            disableConcurrentBuilds()
            buildDiscarder(logRotator(numToKeepStr: '20'))
            preserveStashes(buildCount: 5)
            skipDefaultCheckout()
        }
        stages {
            stage('验证') {
                agent { label "${agentLabel}" }
                options { timeout(time: timeoutMin, unit: 'MINUTES') }
                steps {
                    script {
                        def resolvedTrack = cdResolveTrack(
                            testBranch: testBranch,
                            prodBranch: prodBranch,
                            enableProd: enableProd,
                            env: params['ENV'],
                            branch: firstText(cfg.branch, params['BRANCH'], env.BRANCH_NAME, testBranch),
                        )
                        if (resolvedTrack.notBuilt) {
                            echo resolvedTrack.fatal
                            currentBuild.result = 'NOT_BUILT'
                            return
                        }
                        if (resolvedTrack.fatal) {
                            error(resolvedTrack.fatal)
                        }
                        def useBranch = resolvedTrack.branch
                        if (enableProd && resolvedTrack.track == 'prod' && params['BUILD_ONLY']?.toString() != 'true' && params['BACKUP_ONLY']?.toString() != 'true') {
                            env.CD_TRACK = 'prod'
                            env.CD_BRANCH = useBranch
                            env.CD_PROD_TARGET = img.envs.prod.target
                            prodApprovalGate.validateReleaseNote(
                                project: projectName,
                                target : img.envs.prod.target,
                                branch : useBranch,
                            )
                        }
                        goCheckout(repo: repo, credentialsId: credentialsId, branch: useBranch)

                        // 检出后才知道 docker/Dockerfile，CI 镜像在这里补齐
                        if (!resolved.image) {
                            def ciImage = ''
                            def df = 'docker/Dockerfile'
                            if (fileExists(df)) {
                                for (def raw : readFile(df).readLines()) {
                                    def s = raw.trim()
                                    if (s.startsWith('ARG PYTHON_IMAGE=')) {
                                        ciImage = s.substring('ARG PYTHON_IMAGE='.length()).trim()
                                        break
                                    }
                                }
                            }
                            if (!ciImage) {
                                error('无法确定 Python 基础镜像：请在业务仓 docker/Dockerfile 里写 ARG PYTHON_IMAGE=python:<version>-slim，或在任务里传 image:')
                            }
                            resolved.image = ciImage
                            echo "CI image from docker/Dockerfile ARG PYTHON_IMAGE: ${ciImage}"
                            env.CD_PYTHON_IMAGE = ciImage
                        }

                        def branchName = (env.GIT_BRANCH_NAME ?: useBranch).toString().trim()
                        if (branchName == 'HEAD') {
                            branchName = useBranch
                        }
                        env.CD_BRANCH = branchName
                        env.CD_TRACK = resolvedTrack.track
                        env.CD_ENV_LABEL = resolvedTrack.envLabel
                        env.CD_TEST_TARGET = img.envs.test.target
                        env.CD_PROD_TARGET = img.envs.prod.target
                        env.CD_BACKUP_TARGET = img.envs.backup?.target ?: ''
                        if (params['BACKUP_ONLY']?.toString() == 'true') {
                            env.CD_BACKUP_ONLY = 'true'
                            echo 'BACKUP_ONLY=true，本次只发备用服'
                        }
                        if (params['FORCE_BUILD']?.toString() == 'true') {
                            env.CD_FORCE_BUILD = 'true'
                            echo 'FORCE_BUILD=true，同 commit 也重新构建镜像'
                        }
                        if (params['BUILD_ONLY']?.toString() == 'true') {
                            env.SKIP_DEPLOY = 'true'
                            env.BUILD_ONLY = 'true'
                            echo 'BUILD_ONLY=true，只构建推镜像，不部署'
                        }

                        def needBuildOrDeploy = (env.SKIP_DEPLOY != 'true' || env.BUILD_ONLY == 'true')
                        def imgPlan = null
                        if (needBuildOrDeploy) {
                            def src = cdSourceHash.compute(img)
                            env.CD_SOURCE_HASH = src.hash
                            def cache = cdImageCache.load()
                            imgPlan = cdImageCheck.plan(img, [sourceHash: src.hash, cache: cache])
                        }

                        if (imgPlan?.allExist) {
                            env.CD_IMAGE_REUSED = 'true'
                            def why = imgPlan.reuseBy == 'content-hash' ? "内容指纹 ${env.CD_SOURCE_HASH} → ${imgPlan.reusedShortSha}" : "本次轨道(${env.CD_TRACK})所需镜像已全部存在"
                            echo "[image-reuse] ${why}，跳过 dockerTest 与镜像构建，直接同步配置并进入部署"
                            cdImageCheck.applyEnv(img, imgPlan)
                            cdImageCache.record(img, imgPlan)
                        } else {
                            dockerTest(image: resolved.image, testCmd: resolved.testCmd, env: resolved.env,
                                       registryCredential: img.registryCredential)

                            if (needBuildOrDeploy) {
                                pythonImageBuild(img, imgPlan)
                                cdImageCache.record(img, imgPlan)
                            }
                        }
                        if (env.SKIP_DEPLOY != 'true') {
                            def includes = [img.envs.test.deploy.composeFile]
                            def cd = img.envs.test.deploy.configDir
                            if (cd) {
                                includes << "${cd}/*"
                            }
                            def hf = img.envs.test.deploy.healthFile
                            if (hf) {
                                includes << hf
                            }
                            bytebaseMigration.pack(img.project)
                            stash name: stashName, includes: includes.unique().join(',')
                            echo "stashed deploy assets: ${includes.unique().join(', ')}"

                            writeFile file: 'artifact.txt', text: """sha=${env.GIT_SHA}
full=${env.GIT_FULL}
author=${env.GIT_AUTHOR}
branch=${env.CD_BRANCH}
track=${env.CD_TRACK}
testTarget=${env.CD_TEST_TARGET}
prodTarget=${env.CD_PROD_TARGET}
testImage=${env.CD_TEST_IMAGE ?: ''}
prodImage=${env.CD_PROD_IMAGE ?: ''}
build=${env.BUILD_NUMBER}
"""
                            archiveArtifacts artifacts: 'artifact.txt'
                        }
                        env.CD_VERIFY_OK = 'true'
                    }
                }
            }

            stage('确认测发') {
                when {
                    expression {
                        return env.SKIP_DEPLOY != 'true' && env.CD_VERIFY_OK == 'true' &&
                            env.CD_TRACK == 'test' && testConfirm
                    }
                }
                agent none
                steps {
                    script {
                        def allowed = permittedReleasers()
                        if (!allowed) {
                            error('没有可确认测发的账号。请在任务权限里授予「测试环境发布」。')
                        }
                        def msg = "确认把 ${env.GIT_SHA}（${env.CD_BRANCH}）部署到测试服 ${env.CD_TEST_TARGET}？\n作者：${displayOr(env.GIT_AUTHOR, '未知')}\n说明：${env.GIT_SUBJECT}"
                        def approver = timeout(time: testApprovalHours, unit: 'HOURS') {
                            input message: msg, ok: '部署测试服', submitter: allowed, submitterParameter: 'TEST_APPROVER'
                        }
                        env.CD_TEST_APPROVER = displayOr(approver, '未知')
                    }
                }
            }

            stage('自动部署测试服') {
                when {
                    expression {
                        return env.SKIP_DEPLOY != 'true' && env.CD_BACKUP_ONLY != 'true' &&
                            env.CD_VERIFY_OK == 'true' && env.CD_TRACK == 'test'
                    }
                }
                agent { label "${deployLabel}" }
                options { timeout(time: deployTimeoutMin, unit: 'MINUTES') }
                steps {
                    script {
                        env.CD_DEPLOY_TARGET = env.CD_TEST_TARGET
                        env.CD_ENV_LABEL = '测试'
                        unstash stashName
                        imageDeploy(img, 'test')
                        env.CD_TEST_DEPLOYED = 'true'
                        def reuseTag = env.CD_IMAGE_REUSED == 'true' ? '｜复用镜像' : ''
                        currentBuild.displayName = "#${env.BUILD_NUMBER} 测试部署 ${env.GIT_SHA}"
                        currentBuild.description = "测试 ${env.CD_TEST_TARGET}｜${img.envs.test.platform}${reuseTag}｜作者 ${env.GIT_AUTHOR}：${env.GIT_SUBJECT}"
                        if (notify) {
                            cdNotify('testAuto', [credentialId: dingtalkCredential, project: projectName])
                        }
                    }
                }
            }

            stage('部署测试服') {
                when {
                    expression {
                        return env.SKIP_DEPLOY != 'true' && env.CD_BACKUP_ONLY != 'true' &&
                            env.CD_VERIFY_OK == 'true' && env.CD_TRACK == 'prod'
                    }
                }
                agent { label "${deployLabel}" }
                options { timeout(time: deployTimeoutMin, unit: 'MINUTES') }
                steps {
                    script {
                        env.CD_DEPLOY_TARGET = env.CD_TEST_TARGET
                        env.CD_ENV_LABEL = '测试'
                        unstash stashName
                        imageDeploy(img, 'test')
                        env.CD_TEST_DEPLOYED = 'true'
                        currentBuild.displayName = "#${env.BUILD_NUMBER} 测试部署 ${env.GIT_SHA}"
                        def link = bytebaseMigration.descLink()
                        if (link) {
                            currentBuild.description = "待审批正式 ${env.CD_PROD_TARGET}｜${link}"
                        }
                        if (notify) {
                            cdNotify('testDeployed', [credentialId: dingtalkCredential, project: projectName])
                        }
                    }
                }
            }

            stage('审批正式') {
                when {
                    expression {
                        return enableProd && env.SKIP_DEPLOY != 'true' && env.CD_VERIFY_OK == 'true' &&
                            env.CD_TRACK == 'prod' && env.CD_TEST_DEPLOYED == 'true'
                    }
                }
                agent none
                steps {
                    script {
                        def migNotice = bytebaseMigration.approvalNotice()
                        def extraNotice = migNotice ?: ''
                        prodApprovalGate.require(
                            project     : projectName,
                            target      : env.CD_PROD_TARGET,
                            branch      : env.CD_BRANCH,
                            version     : env.GIT_SHA,
                            image       : "${env.CD_PROD_IMAGE ?: ''}（${img.envs.prod.platform}）",
                            ok          : '发布正式服',
                            timeoutHours: approvalHours,
                            extraNotice : extraNotice,
                        )
                        currentBuild.displayName = "#${env.BUILD_NUMBER} ${env.CD_PROD_APPROVER} 正式发布 ${env.GIT_SHA}"
                        currentBuild.description = "待部署正式 ${env.CD_PROD_TARGET}｜批准 ${env.CD_PROD_APPROVER}｜发布说明：${prodApprovalGate.noteSummary(80)}"
                    }
                }
            }

            stage('部署正式服') {
                when {
                    expression {
                        return enableProd && env.SKIP_DEPLOY != 'true' && env.CD_VERIFY_OK == 'true' &&
                            env.CD_TRACK == 'prod' && env.CD_TEST_DEPLOYED == 'true'
                    }
                }
                agent { label "${deployLabel}" }
                options { timeout(time: deployTimeoutMin, unit: 'MINUTES') }
                steps {
                    script {
                        prodApprovalGate.assertApproved(deployStage: '部署正式服', project: projectName)
                        env.CD_DEPLOY_TARGET = env.CD_PROD_TARGET
                        env.CD_ENV_LABEL = '正式'
                        unstash stashName
                        imageDeploy(img, 'prod')
                        env.CD_PROD_DEPLOYED = 'true'
                        currentBuild.displayName = "#${env.BUILD_NUMBER} 正式部署 ${env.GIT_SHA}"
                        currentBuild.description = "正式 ${env.CD_PROD_TARGET}｜${img.envs.prod.platform}｜批准 ${displayOr(env.CD_PROD_APPROVER, '未知')}｜发布说明：${prodApprovalGate.noteSummary(80)}｜作者 ${displayOr(env.GIT_AUTHOR, '未知')}"
                    }
                }
            }

            stage('部署备用服') {
                when {
                    expression {
                        return enableProd && env.SKIP_DEPLOY != 'true' &&
                            (env.CD_BACKUP_ONLY == 'true' ||
                                (env.CD_TRACK == 'prod' && env.CD_PROD_DEPLOYED == 'true')) &&
                            env.CD_BACKUP_TARGET != '' && img.envs.backup != null
                    }
                }
                agent { label "${deployLabel}" }
                options { timeout(time: deployTimeoutMin, unit: 'MINUTES') }
                steps {
                    script {
                        catchError(buildResult: 'UNSTABLE', stageResult: 'FAILURE') {
                            env.CD_DEPLOY_TARGET = env.CD_BACKUP_TARGET
                            env.CD_ENV_LABEL = '备用'
                            unstash stashName
                            imageDeploy(img, 'backup')
                            env.CD_BACKUP_DEPLOYED = 'true'
                        }
                    }
                }
            }
        }
        post {
            success {
                script {
                    if (env.SKIP_DEPLOY == 'true') {
                        echo "pythonCd SUCCESS 仅构建 project=${projectName} sha=${env.GIT_SHA}"
                    } else if (env.CD_PROD_DEPLOYED == 'true') {
                        node("${deployLabel}") {
                            prodApprovalGate.recordResult('SUCCESS', [project: projectName, archive: true])
                            if (notify) {
                                cdNotify('prodDeployed', [credentialId: dingtalkCredential, project: projectName])
                            }
                        }
                    }
                }
            }
            failure {
                script {
                    echo "pythonCd FAILED project=${projectName} sha=${env.GIT_SHA} track=${env.CD_TRACK}"
                    node("${deployLabel}") {
                        prodApprovalGate.recordResult('FAILURE', [project: projectName, archive: true])
                        if (notify) {
                            cdNotify('failure', [credentialId: dingtalkCredential, project: projectName])
                        }
                    }
                }
            }
            aborted {
                script {
                    if (env.SKIP_DEPLOY != 'true') {
                        node("${deployLabel}") {
                            prodApprovalGate.recordResult('ABORTED', [project: projectName, archive: true])
                            if (notify) {
                                cdNotify('aborted', [credentialId: dingtalkCredential, project: projectName])
                            }
                        }
                    }
                }
            }
        }
    }
}

def permittedReleasers() {
    def text = (env.TEST_RELEASERS ?: 'admin').toString().trim()
    def ids = text ? text.split(',').collect { it?.trim() }.findAll { it && it != 'null' } : []
    if (!ids.contains('admin')) {
        ids = ['admin'] + ids
    }
    return ids.unique().join(',')
}

def permittedProdReleasers() {
    return prodApprovalGate.approvers()
}

/** 角色里有「发布正式服」权限、且范围包含本任务的用户，也允许点发布。 */
@NonCPS
def prodRoleUsers() {
    return prodApprovalGate.prodRoleUsers()
}

def displayOr(Object raw, String fallback = '') {
    def t = raw?.toString()?.trim()
    return t ? t : fallback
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
