// CD 统一骨架。go / php / python / nextjs 四个入口（*CdPipeline）都只是薄入口，内部调用本函数。
//
//   cdCore('php', cfg, hooks)
//
// 用户可见阶段：
//   测试环境：检出与校验 → AI 评审 → 构建镜像 → 部署测试
//   生产环境：检出与校验 → AI 评审 → 构建镜像 → 部署测试 → 发布审批 → 部署生产
//   （检出与校验、AI 评审、构建镜像在同一个「构建」父阶段里共用 worker 工作区；备用服与结果校验/打 tag 在「部署生产」里）
// 内部步骤（日志里有标记，不单独成阶段）：获取发布版本、镜像复用判断、迁表 / Bytebase、通知、备用服。
//
// 配置：入口先过 cdConfig（company → stack → targets → 项目），所以项目 Jenkinsfile 只写差异。
// 参数：本函数自己生成（cdParams），项目 Jenkinsfile 不再写 properties。
// 状态：cdStatus 统一标题、描述和终态；审计 / 通知只在 post 里各发一次。
//
// hooks（栈差异，均为闭包，参数 c 是上下文 Map：cfg / img / resolved / projectName / stashName）：
//   settings(cfg)           必填。返回 [resolved: <CI 设置>, img: <镜像发布设置>]
//   afterCheckout(c)        可选。检出后：补 CI 镜像、判断「只改文档」等；可设 env.SKIP_DEPLOY='true'
//   verify(c, imgPlan)      必填。跑测试 / 静态检查（镜像复用时跳过）
//   build(c, imgPlan)       必填。构建并推送镜像
//   stash(c)                必填。把部署用的 compose / 配置 stash 给部署机
//   unstash(c)              必填。在部署机取回
//   descExtra(c)            可选。返回要追加到描述里的文字（如迁表链接）
//   afterTestDeploy(c)      可选。部署测试之后（如 Laravel 生产库预演）
//   approvalNotice(c)       可选。审批弹窗追加提示（如迁表变更）
//   项目 cfg.hooks.before/afterTestDeploy、before/afterProdDeploy、before/afterBackupDeploy 也会被调用。

def call(String stack, Map cfg0, Map hooks) {
    def cfg = cdConfig(stack, cfg0)
    def st = hooks.settings.call(cfg)
    def resolved = st.resolved
    def img = st.img
    def projectName = (img.project ?: cfg.projectName ?: 'app').toString()

    def repo = firstText(cfg.repo, env.REPO_URL)
    def credentialsId = firstText(cfg.credentialsId, env.CRED_ID, 'github-token')
    def agentLabel = firstText(cfg.label, 'build')
    def deployLabel = firstText(cfg.deployLabel, agentLabel)
    def timeoutMin = (cfg.timeoutMinutes ?: 40) as int
    def deployTimeoutMin = (cfg.deployTimeoutMinutes ?: 45) as int
    def dingtalkCredential = firstText(cfg.dingtalkCredential, 'dingtalk-webhook')
    env.CD_DINGTALK_CREDENTIAL = dingtalkCredential   // prodApprovalGate 审计告警用同一个钉钉凭据
    def registryCredential = firstText(img.registryCredential, cfg.registryCredential, 'volcengine-registry')
    def testBranch = firstText(cfg.testBranch, 'test')
    def prodBranch = firstText(cfg.prodBranch, cdDefaultProdBranch(stack))
    def approvalHours = (cfg.prodApprovalHours ?: cfg.approvalHours ?: 24) as int
    def testApprovalHours = (cfg.testApprovalHours ?: cfg.approvalHours ?: 8) as int
    def testConfirm = (cfg.testConfirm == true || cfg.testConfirm?.toString() == 'true')
    def enableProd = !(cfg.enableProd == false || cfg.enableProd?.toString() == 'false')
    def notify = !(cfg.notify == false || cfg.notify?.toString() == 'false')
    def keepBuilds = (cfg.keepBuilds ?: 20).toString()
    def stashName = "${stack}-cd-assets-${env.BUILD_NUMBER}"
    def c = [cfg: cfg, img: img, resolved: resolved, projectName: projectName, stashName: stashName, stack: stack]
    def imgPlan = null
    def needBuildOrDeploy = false

    // 固定动作（查看日志 / 健康检查 / 重启）：不进发布流程
    opsAction.record(img, cfg)
    if (opsAction.handles()) {
        opsAction.run(img, cfg + [deployLabel: deployLabel])
        return
    }

    // 参数由流水线统一生成；换新脚本后的第一次运行只刷新参数页（cdParamsGuard，NOT_BUILT），之后再跑 DRY_RUN / 发布
    def defineParams = { properties([parameters(cdParams(stack: stack, testBranch: testBranch, prodBranch: prodBranch, enableProd: enableProd && img.envs.prod != null, hasTest: img.envs.test != null, backup: img.envs.backup != null))]) }
    if (cdParamsGuard(defineParams)) {
        return
    }

    pipeline {
        agent none
        options {
            timestamps()
            disableConcurrentBuilds()
            buildDiscarder(logRotator(numToKeepStr: keepBuilds))
            preserveStashes(buildCount: 5)
            skipDefaultCheckout()
        }
        stages {
            stage('构建') {
                agent { label "${agentLabel}" }
                options { timeout(time: timeoutMin, unit: 'MINUTES') }
                stages {
                    stage('检出与校验') {
                        steps {
                            script {
                                // 获取发布版本：ENV / BRANCH 校验（非法 ENV 在这里直接报中文错误，不会检出）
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
                                    env.CD_NOT_BUILT = 'true'
                                    return
                                }
                                if (resolvedTrack.fatal) {
                                    error(resolvedTrack.fatal)
                                }
                                def useBranch = resolvedTrack.branch
                                def backupOnly = params['BACKUP_ONLY']?.toString() == 'true'
                                def buildOnly = params['BUILD_ONLY']?.toString() == 'true'
                                def dryRun = params['DRY_RUN']?.toString() == 'true'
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
                                env.SKIP_DEPLOY = 'false'
                                env.RUN_TEST = 'true'
                                // 检出后再记发布申请，审计里的版本才是这次的 git commit
                                if (enableProd && resolvedTrack.track == 'prod' && !buildOnly && !backupOnly && !dryRun) {
                                    prodApprovalGate.validateReleaseNote(
                                        project: projectName,
                                        target : img.envs.prod.target,
                                        branch : env.CD_BRANCH,
                                        version: env.GIT_SHA,
                                    )
                                }
                                cdStatus.update('构建中')

                                // 运维选项（发布页折叠区，只对管理员显示）
                                if (backupOnly) {
                                    env.CD_BACKUP_ONLY = 'true'
                                    echo 'BACKUP_ONLY=true，本次只发备用服'
                                }
                                if (params['FORCE_BUILD']?.toString() == 'true') {
                                    env.CD_FORCE_BUILD = 'true'
                                    echo 'FORCE_BUILD=true，同 commit 也重新构建镜像'
                                }
                                if (buildOnly) {
                                    env.SKIP_DEPLOY = 'true'
                                    env.BUILD_ONLY = 'true'
                                    echo 'BUILD_ONLY=true，只构建推镜像，不部署'
                                }

                                if (hooks.afterCheckout) {
                                    hooks.afterCheckout.call(c)
                                }

                                if (dryRun) {
                                    env.CD_DRY_RUN = 'true'
                                    env.SKIP_DEPLOY = 'true'
                                    cdDryRun(img, [repo: repo, stack: stack])
                                } else if (env.CD_NOT_BUILT != 'true') {
                                    needBuildOrDeploy = (env.SKIP_DEPLOY != 'true' || env.BUILD_ONLY == 'true')
                                    if (needBuildOrDeploy) {
                                        def srcInfo = cdSourceHash.compute(img)
                                        env.CD_SOURCE_HASH = srcInfo.hash
                                        def cache = cdImageCache.load()
                                        imgPlan = cdImageCheck.plan(img, [sourceHash: srcInfo.hash, cache: cache])
                                    }
                                }
                            }
                        }
                    }

                    stage('AI 评审') {
                        when { expression { return env.CD_NOT_BUILT != 'true' && env.CD_DRY_RUN != 'true' } }
                        steps {
                            script {
                                if (hooks.review) {
                                    hooks.review.call(c, imgPlan)
                                } else if (repo && env.GIT_FULL) {
                                    wedataCiReviewGate(
                                        repositoryUrl: repo,
                                        commit: env.GIT_FULL,
                                        baseCommit: sh(script: 'git rev-parse HEAD^', returnStdout: true).trim(),
                                        environment: env.CD_TRACK,
                                        gitCredentialId: credentialsId,
                                    )
                                } else {
                                    echo 'wedata-ci review skipped: repository or commit is unavailable'
                                }
                            }
                        }
                    }

                    stage('构建镜像') {
                        when { expression { return env.CD_NOT_BUILT != 'true' && env.CD_DRY_RUN != 'true' } }
                        steps {
                            script {
                                if (imgPlan?.allExist) {
                                    // 镜像复用判断
                                    env.CD_IMAGE_REUSED = 'true'
                                    def why = imgPlan.reuseBy == 'content-hash' ? "内容指纹 ${env.CD_SOURCE_HASH} → ${imgPlan.reusedShortSha}" : "本次轨道(${env.CD_TRACK})所需镜像已全部存在"
                                    echo "[image-reuse] ${why}，跳过测试与镜像构建，直接同步配置并进入部署"
                                    cdImageCheck.applyEnv(img, imgPlan)
                                    cdImageCache.record(img, imgPlan)
                                } else if (needBuildOrDeploy) {
                                    hooks.build.call(c, imgPlan)
                                    cdImageCache.record(img, imgPlan)
                                }
                                if (env.SKIP_DEPLOY != 'true') {
                                    // 部署阶段常换节点：把 compose / 配置 / health.txt 先 stash 过去
                                    hooks.stash.call(c)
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
                                    echo "发布候选 ${env.GIT_SHA} track=${env.CD_TRACK} test=${env.CD_TEST_TARGET} prod=${env.CD_PROD_TARGET}"
                                }
                                env.CD_VERIFY_OK = 'true'
                            }
                        }
                    }
                }
            }

            stage('部署测试') {
                when {
                    beforeAgent true
                    beforeOptions true
                    expression {
                        return env.SKIP_DEPLOY != 'true' && env.CD_BACKUP_ONLY != 'true' && env.CD_VERIFY_OK == 'true'
                    }
                }
                agent { label "${deployLabel}" }
                options { timeout(time: deployTimeoutMin, unit: 'MINUTES') }
                steps {
                    script {
                        if (testConfirm && env.CD_TRACK == 'test') {
                            def allowed = permittedReleasers()
                            if (!allowed) {
                                error('没有可确认测试发布的账号。请在任务权限里授予「测试环境发布」。')
                            }
                            def msg = "确认把 ${env.GIT_SHA}（${env.CD_BRANCH}）部署到测试环境 ${env.CD_TEST_TARGET}？\n作者：${displayOr(env.GIT_AUTHOR, '未知')}\n说明：${env.GIT_SUBJECT}"
                            def approver = timeout(time: testApprovalHours, unit: 'HOURS') {
                                input message: msg, ok: '确认发布', submitter: allowed, submitterParameter: 'TEST_APPROVER'
                            }
                            env.CD_TEST_APPROVER = displayOr(approver, '未知')
                        }
                        env.CD_DEPLOY_TARGET = env.CD_TEST_TARGET
                        env.CD_ENV_LABEL = '测试'
                        hooks.unstash.call(c)
                        runHook(cfg, 'beforeTestDeploy')
                        imageDeploy(img, 'test')
                        runHook(cfg, 'afterTestDeploy')
                        env.CD_TEST_DEPLOYED = 'true'
                        if (hooks.afterTestDeploy && env.CD_TRACK == 'prod') {
                            hooks.afterTestDeploy.call(c)
                        }
                        if (hooks.descExtra) {
                            env.CD_DESC_EXTRA = (hooks.descExtra.call(c) ?: '').toString()
                        }
                        if (env.CD_IMAGE_REUSED == 'true') {
                            echo '本次复用已有镜像'
                        }
                        if (env.CD_TRACK == 'prod') {
                            // 把生产镜像 digest 记下来，审批和部署时比对
                            env.CD_PROD_IMAGE_DIGEST = cdImageDigest(env.CD_PROD_IMAGE ?: '', registryCredential)
                            if (env.CD_PROD_IMAGE_DIGEST) {
                                echo "生产镜像 digest ${env.CD_PROD_IMAGE_DIGEST}"
                            }
                            cdStatus.update('待审批')
                            if (notify) {
                                cdNotify('testDeployed', [credentialId: dingtalkCredential, project: projectName])
                            }
                        } else {
                            cdStatus.update('部署中')
                            if (notify) {
                                cdNotify('testAuto', [credentialId: dingtalkCredential, project: projectName])
                            }
                            echo "VERIFY OK track=${env.CD_TRACK} test=${env.CD_TEST_DEPLOYED == 'true'}"
                        }
                    }
                }
            }

            stage('发布审批') {
                when {
                    expression {
                        return enableProd && env.SKIP_DEPLOY != 'true' && env.CD_VERIFY_OK == 'true' &&
                            env.CD_TRACK == 'prod' && env.CD_TEST_DEPLOYED == 'true'
                    }
                }
                agent none
                steps {
                    script {
                        def extraNotice = hooks.approvalNotice ? (hooks.approvalNotice.call(c) ?: '') : ''
                        prodApprovalGate.require(
                            project       : projectName,
                            target        : env.CD_PROD_TARGET,
                            branch        : env.CD_BRANCH,
                            version       : env.GIT_SHA,
                            image         : (env.CD_PROD_IMAGE ?: '').toString(),
                            ok            : '批准发布',
                            timeoutHours  : approvalHours,
                            timeoutMinutes: cfg.prodApprovalMinutes,
                            extraNotice   : extraNotice,
                            digest        : env.CD_PROD_IMAGE_DIGEST ?: '',
                        )
                        cdStatus.update('部署中')
                    }
                }
            }

            stage('部署生产') {
                when {
                    beforeAgent true
                    beforeOptions true
                    expression {
                        if (!enableProd || env.SKIP_DEPLOY == 'true' || env.CD_VERIFY_OK != 'true') {
                            return false
                        }
                        def prodFlow = env.CD_TRACK == 'prod' && env.CD_TEST_DEPLOYED == 'true'
                        def backupOnly = env.CD_BACKUP_ONLY == 'true' && env.CD_BACKUP_TARGET != '' && img.envs.backup != null
                        return prodFlow || backupOnly
                    }
                }
                agent { label "${deployLabel}" }
                options { timeout(time: deployTimeoutMin, unit: 'MINUTES') }
                steps {
                    script {
                        if (env.CD_BACKUP_ONLY != 'true') {
                            prodApprovalGate.assertApproved(
                                project: projectName,
                                sha    : env.GIT_SHA,
                                target : env.CD_PROD_TARGET,
                                image  : env.CD_PROD_IMAGE ?: '',
                                digest : env.CD_APPROVED_DIGEST ? cdImageDigest(env.CD_PROD_IMAGE ?: '', registryCredential) : '',
                            )
                            env.CD_DEPLOY_TARGET = env.CD_PROD_TARGET
                            env.CD_ENV_LABEL = '正式'
                            hooks.unstash.call(c)
                            runHook(cfg, 'beforeProdDeploy')
                            imageDeploy(img, 'prod')
                            runHook(cfg, 'afterProdDeploy')
                            env.CD_PROD_DEPLOYED = 'true'
                        }
                        // 备用服：失败只把构建标黄，不回退生产
                        if (env.CD_BACKUP_TARGET != '' && img.envs.backup != null) {
                            catchError(buildResult: 'UNSTABLE', stageResult: 'FAILURE') {
                                env.CD_DEPLOY_TARGET = env.CD_BACKUP_TARGET
                                env.CD_ENV_LABEL = '备用'
                                hooks.unstash.call(c)
                                runHook(cfg, 'beforeBackupDeploy')
                                imageDeploy(img, 'backup')
                                runHook(cfg, 'afterBackupDeploy')
                                env.CD_BACKUP_DEPLOYED = 'true'
                            }
                            echo (env.CD_BACKUP_DEPLOYED == 'true'
                                ? "CD BACKUP OK ${env.CD_BACKUP_TARGET} image=${env.CD_BACKUP_IMAGE}"
                                : "CD BACKUP FAILED ${env.CD_BACKUP_TARGET}（生产已发布，请人工补发备用）")
                        }
                        def okTest = env.CD_TEST_DEPLOYED == 'true'
                        def okProd = env.CD_PROD_DEPLOYED == 'true'
                        def okBackup = env.CD_BACKUP_DEPLOYED == 'true'
                        if (env.CD_BACKUP_ONLY == 'true') {
                            if (!okBackup) {
                                unstable('备用服未部署成功')
                            }
                        } else if (env.CD_TRACK == 'prod') {
                            if (!(okTest && okProd)) {
                                error("结果校验失败：测试=${okTest} 生产=${okProd}")
                            }
                        }
                        echo "VERIFY OK track=${env.CD_TRACK} test=${okTest} prod=${okProd} backup=${okBackup}"
                        if (env.CD_TRACK == 'prod' && env.CD_PROD_DEPLOYED == 'true' && env.CD_BACKUP_ONLY != 'true' && env.CD_DRY_RUN != 'true') {
                            cdGitTag(
                                repo              : repo,
                                credentialsId     : credentialsId,
                                label             : agentLabel,
                                project           : projectName,
                                dingtalkCredential: dingtalkCredential,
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
                        currentBuild.description = "演练完成｜${env.CD_BRANCH ?: ''}｜${(env.GIT_SHA ?: '').take(7)}"
                    } else if (env.SKIP_DEPLOY == 'true') {
                        echo "${stack}Cd SUCCESS 仅构建 project=${projectName} sha=${env.GIT_SHA}"
                    } else if (env.CD_NOT_BUILT != 'true') {
                        cdStatus.finish('success')
                        if (env.CD_PROD_DEPLOYED == 'true' || (env.CD_BACKUP_ONLY == 'true' && env.CD_BACKUP_DEPLOYED == 'true')) {
                            node("${deployLabel}") {
                                prodApprovalGate.recordResult('SUCCESS', [project: projectName, archive: true])
                                if (notify) {
                                    cdNotify('prodDeployed', [credentialId: dingtalkCredential, project: projectName])
                                }
                            }
                        }
                    }
                }
            }
            failure {
                script {
                    echo "${stack}Cd FAILED project=${projectName} sha=${env.GIT_SHA} track=${env.CD_TRACK}"
                    node("${deployLabel}") {
                        cdStatus.finish('failure')
                        prodApprovalGate.recordResult('FAILURE', [project: projectName, archive: true])
                        if (notify) {
                            cdNotify('failure', [credentialId: dingtalkCredential, project: projectName])
                        }
                    }
                }
            }
            unstable {
                script {
                    // 备用服失败：主服已发布但构建黄色。补审计和通知（success 不会触发）
                    echo "CD UNSTABLE project=${projectName} sha=${env.GIT_SHA} track=${env.CD_TRACK}"
                    // success 里审计写入失败也会标黄，已记录过结果的不重复处理
                    if (env.SKIP_DEPLOY != 'true' && env.CD_RESULT_RECORDED != 'true' && (env.CD_TRACK == 'prod' || env.CD_BACKUP_ONLY == 'true')) {
                        node("${deployLabel}") {
                            cdStatus.finish('unstable')
                            prodApprovalGate.recordResult('UNSTABLE', [project: projectName, archive: true])
                            if (notify) {
                                cdNotify('prodDeployed', [credentialId: dingtalkCredential, project: projectName])
                            }
                        }
                    }
                }
            }
            aborted {
                script {
                    if (env.SKIP_DEPLOY != 'true') {
                        node("${deployLabel}") {
                            cdStatus.finish('aborted')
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

def runHook(Map cfg, String name) {
    if (cfg.hooks instanceof Map && cfg.hooks[name] instanceof Closure) {
        cfg.hooks[name].call()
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
