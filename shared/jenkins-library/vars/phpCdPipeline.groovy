// PHP CI/CD（单任务）。骨架与 goCdPipeline 一致：验证 → 打镜像 → 部署测试服 → 审批 → 正式服 →（可选）备用服。
//
// CI：build 节点，dockerTest + phpSettings 默认检查项（composer install / audit / php -l / phpunit / 静态分析）。
// CD：业务仓 Dockerfile 打镜像推仓库，目标机只 pull + compose up（resources/deploy.sh），失败回滚上一版镜像。
//
// 业务仓约定（PHP 标准模板，详见 docker/README.md）：
//   根 Dockerfile                      ARG TARGETARCH，一份文件打 amd64/arm64
//   docker/docker-compose.yaml         占位符版
//   docker/health.txt                  发布后验收清单
//   docker/*.conf                      每次发布覆盖到 /data/stacks/<project>/
//
// 只用 CI 请用 phpPipeline。

def call(Map cfg = [:]) {
    def repo = firstText(cfg.repo, env.REPO_URL)
    def credentialsId = firstText(cfg.credentialsId, env.CRED_ID, 'github-token')
    def agentLabel = firstText(cfg.label, 'build')
    def deployLabel = firstText(cfg.deployLabel, agentLabel)
    def timeoutMin = (cfg.timeoutMinutes ?: 40) as int
    def deployTimeoutMin = (cfg.deployTimeoutMinutes ?: 45) as int
    def dingtalkCredential = firstText(cfg.dingtalkCredential, 'dingtalk-webhook')
    def resolved = phpSettings(cfg)
    def img = phpImageSettings(cfg)
    def projectName = img.project
    def testBranch = firstText(cfg.testBranch, 'test')
    def prodBranch = firstText(cfg.prodBranch, 'main')
    def approvalHours = (cfg.prodApprovalHours ?: cfg.approvalHours ?: 24) as int
    def testApprovalHours = (cfg.testApprovalHours ?: cfg.approvalHours ?: 8) as int
    def testConfirm = (cfg.testConfirm == true || cfg.testConfirm?.toString() == 'true')
    def enableProd = (cfg.enableProd == true || cfg.enableProd?.toString() == 'true')
    def notify = !(cfg.notify == false || cfg.notify?.toString() == 'false')
    def stashName = "php-cd-assets-${env.BUILD_NUMBER}"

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
                        // 运维后门（发布页不展示）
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
                            // PHP CI/镜像构建共用：腾讯云 composer dist 预取脚本（worker 上 HTTP/2 常 567）
                            writeFile file: '.ci/composer-prefetch-tencent.php', text: libraryResource('php-ci/composer-prefetch-tencent.php')
                            dockerTest(image: resolved.image, testCmd: resolved.testCmd, env: resolved.env,
                                       registryCredential: img.registryCredential)

                            if (needBuildOrDeploy) {
                                phpImageBuild(img, imgPlan)
                                cdImageCache.record(img, imgPlan)
                            }
                        }
                        if (env.SKIP_DEPLOY != 'true') {
                            // 部署阶段常换节点：把 compose / 配置目录 / health.txt 先 stash 过去
                            def includes = [img.envs.test.deploy.composeFile]
                            def cd = img.envs.test.deploy.configDir
                            if (cd) {
                                includes << "${cd}/*"
                            }
                            if (!(img.migrationMode in ['laravel', 'none'])) {
                                bytebaseMigration.pack(img.project)
                            } else {
                                env.CD_BB_ENABLED = 'false'
                                echo "Migration mode=${img.migrationMode}: skip Bytebase pack"
                            }
                            stash name: stashName, includes: includes.join(',')
                            echo "stashed deploy assets: ${includes.join(', ')}"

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

            // —— 测试分支：需要时先人工确认 ——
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
                        def link = bytebaseMigration.descLink()
                        def migLink = link ? "｜${link}" : ''
                        currentBuild.description = "测试 ${env.CD_TEST_TARGET}｜${img.envs.test.platform}${reuseTag}｜作者 ${env.GIT_AUTHOR}：${env.GIT_SUBJECT}${migLink}"
                        if (notify) {
                            cdNotify('testAuto', [credentialId: dingtalkCredential, project: projectName])
                        }
                    }
                }
            }

            // —— 正式分支：先同步测试服验收，再审批正式 ——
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
                        if (enableProd && img.migrationMode == 'laravel') {
                            try {
                                imageDeploy.preview(img, 'prod')
                            } catch (Throwable t) {
                                echo "WARN: 正式库预演失败：${t.message}"
                                env.CD_MIGRATION_HAS_CHANGE = 'true'
                                env.CD_MIGRATION_SUMMARY = '⚠️ 正式库预演失败（请核对控制台日志）'
                            }
                        }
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
                        def approved = prodApprovalGate.require(
                            project     : projectName,
                            target      : env.CD_PROD_TARGET,
                            branch      : env.CD_BRANCH,
                            version     : env.GIT_SHA,
                            image       : "${env.CD_PROD_IMAGE ?: ''}（${img.envs.prod.platform}）",
                            ok          : '发布正式服',
                            timeoutHours: approvalHours,
                            extraNotice : extraNotice,
                        )
                        def noteShort = prodApprovalGate.noteSummary(80)
                        currentBuild.displayName = "#${env.BUILD_NUMBER} ${env.CD_PROD_APPROVER} 正式发布 ${env.GIT_SHA}"
                        currentBuild.description = "待部署正式 ${env.CD_PROD_TARGET}｜批准 ${env.CD_PROD_APPROVER}｜发布说明：${noteShort}"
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
                        // 备用服失败只把构建标黄，不回退正式服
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
                        echo "phpCd SUCCESS 仅构建 project=${projectName} sha=${env.GIT_SHA}"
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
                    echo "phpCd FAILED project=${projectName} sha=${env.GIT_SHA} track=${env.CD_TRACK}"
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
