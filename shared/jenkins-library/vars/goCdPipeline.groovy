// Go 验证 + 发布（单任务）。
//
// 日常入口（2026-12-08）：侧栏「发布」→ 选测试服/正式服 → 选分支 → 点发布。
//   测试服：任意非主分支；点发布后 CI → 镜像 → 部署测试服（不自动、不 webhook）。
//   正式服：分支锁 prodBranch；先部署测试服 → 人工「发布正式服」→ 正式服。
//
// 兼容：仍可读旧 BRANCH 推断轨道；PR_NUMBER 有值时走 PR 模式（合并复验，仅手工带参触发）。
// enableProd 缺省 true。显式 false：不跑正式阶段；选正式服记 NOT_BUILT。
// requireAiReview：仅当测服且分支=testBranch 时检查 AI；其他功能分支不拦。
// 只要验证请用 goPipeline；本入口自带完整 pipeline{}，勿嵌进其他剧本。
//
// 打包与部署：goImageBuild 在 worker 打镜像；imageDeploy 到目标机只 pull + compose up。

def call(Map cfg = [:]) {
    def resolved = goSettings(cfg)
    def repo = firstText(cfg.repo, env.REPO_URL)
    def credentialsId = firstText(cfg.credentialsId, env.CRED_ID, 'github-token')
    def agentLabel = firstText(cfg.label, 'build')
    def deployLabel = firstText(cfg.deployLabel, agentLabel)
    echo "goCdPipeline labels: agent=${agentLabel} deploy=${deployLabel}"
    def timeoutMin = (cfg.timeoutMinutes ?: 40) as int
    def checkMigrations = cfg.checkMigrations == true || cfg.checkMigrations?.toString() == 'true'
    def dingtalkCredential = firstText(cfg.dingtalkCredential, 'dingtalk-webhook')
    def registryCredential = firstText(cfg.registryCredential, 'volcengine-registry')
    // 发布配置（镜像、环境、compose）统一在 goImageSettings 里整理，默认值都在那里。
    def img = goImageSettings(cfg)
    def testBranch = firstText(cfg.testBranch, 'test')
    def prodBranch = firstText(cfg.prodBranch, 'master')
    def testDeployTarget = img.envs.test.target
    def prodDeployTarget = img.envs.prod.target
    def projectName = firstText(cfg.projectName, 'app')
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
    // 测试分支部署前是否需要人工确认。默认关闭，按项目用 testConfirm: true 开启。
    def testConfirm = (cfg.testConfirm == true || cfg.testConfirm?.toString() == 'true')
    // 缺省开启。只有显式 false 才关正式阶段。
    def enableProd = !(cfg.enableProd == false || cfg.enableProd?.toString() == 'false')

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
            preserveStashes(buildCount: 5)   // 失败后可 Restart from Stage（选「审批正式」）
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
                        // 正式轨道在验证/构建/部署测试服之前强校验「发布说明」并记录申请人
                        if (enableProd && resolvedTrack.track == 'prod' && params['BUILD_ONLY']?.toString() != 'true') {
                            env.CD_TRACK = 'prod'
                            env.CD_BRANCH = useBranch
                            env.CD_PROD_TARGET = prodDeployTarget
                            prodApprovalGate.validateReleaseNote(
                                project: projectName,
                                target : prodDeployTarget,
                                branch : useBranch,
                            )
                        }
                        goCheckout(
                            repo: repo,
                            credentialsId: credentialsId,
                            branch: useBranch,
                            headSha: firstText(cfg.headSha, params['HEAD_SHA'])
                        )

                        // 检出后才知道 Dockerfile，CI 镜像在这里补齐（与正式构建同一版本）。
                        // 写了 build.dockerfile 就读那份；没写才读仓库根 Dockerfile。
                        if (!resolved.image) {
                            def dockerFilePath = ''
                            if (cfg.build instanceof Map) {
                                dockerFilePath = (cfg.build.dockerfile ?: '').toString().trim()
                            }
                            if (!dockerFilePath) {
                                dockerFilePath = 'Dockerfile'
                            }
                            def ciImage = ''
                            if (fileExists(dockerFilePath)) {
                                for (def raw : readFile(dockerFilePath).readLines()) {
                                    def s = raw.trim()
                                    if (s.startsWith('ARG GO_IMAGE=')) {
                                        ciImage = s.substring('ARG GO_IMAGE='.length()).trim()
                                        break
                                    }
                                }
                            }
                            if (!ciImage) {
                                error("无法确定 Go 版本：${dockerFilePath} 里没有 ARG GO_IMAGE=golang:<version>")
                            }
                            resolved.image = ciImage
                            echo "CI image from ${dockerFilePath} ARG GO_IMAGE: ${ciImage}"
                            env.CD_GO_IMAGE = ciImage
                        }

                        def branchName = (env.GIT_BRANCH_NAME ?: useBranch).toString().trim()
                        if (branchName == 'HEAD') {
                            branchName = useBranch
                        }
                        env.CD_BRANCH = branchName
                        env.CD_TRACK = resolvedTrack.track
                        env.CD_ENV_LABEL = resolvedTrack.envLabel
                        env.CD_TEST_TARGET = testDeployTarget
                        env.CD_PROD_TARGET = prodDeployTarget
                        env.CD_BACKUP_TARGET = img.envs.backup?.target ?: ''
                        env.CD_PR_MODE = prMode ? 'true' : 'false'
                        env.CD_PR_NUMBER = prNumber
                        env.CD_PR_VERIFIED_SHA = env.GIT_FULL ?: ''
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

                        // AI 门禁只拦「约定的 test 分支」；功能分支手动发测服不要求 AI
                        if (requireAiReview && env.CD_TRACK == 'test' && branchName == testBranch && env.SKIP_DEPLOY != 'true') {
                            def gate = testAiGate(repo, credentialsId, env.GIT_FULL, testBranch)
                            if (gate != 'clean') {
                                error("测试分支不构建：${aiGateReason(gate)}。请向 ${testBranch} 提 PR，等 auto-ci 结论为 No findings。当前 ${env.GIT_SHA}。")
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

                        // 运维后门（发布页不展示）：BUILD_ONLY / FORCE_BUILD / HEAD_SHA 仍可读
                        def buildOnly = params['BUILD_ONLY']?.toString() == 'true'
                        if (buildOnly) {
                            env.SKIP_DEPLOY = 'true'
                            env.BUILD_ONLY = 'true'
                            echo 'BUILD_ONLY=true, build and push image but skip deploy'
                        }
                        if (params['FORCE_BUILD']?.toString() == 'true') {
                            env.CD_FORCE_BUILD = 'true'
                            echo 'FORCE_BUILD=true，同 commit 也重新构建镜像'
                        }

                        // FLOW_TEST=true：跳过单测，只跑 CD 状态流转（本地验收用）
                        def flowTest = params['FLOW_TEST']?.toString() == 'true'
                        if (flowTest) {
                            env.RUN_TEST = 'false'
                            echo 'FLOW_TEST=true, skip unit tests (CD flow only)'
                        }

                        def needBuildOrDeploy = (env.SKIP_DEPLOY != 'true' || env.BUILD_ONLY == 'true') && !(prMode && env.CD_TRACK == 'prod')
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
                            echo "[image-reuse] ${why}，跳过 CI 验证、构建与 swagger，直接同步配置并进入部署"
                            cdImageCheck.applyEnv(img, imgPlan)
                            cdImageCache.record(img, imgPlan)
                            stashComposeForDeploy(img)
                        } else {
                            goVerify(
                                checkout: false,
                                checkMigrations: checkMigrations && !flowTest,
                                test: env.RUN_TEST != 'false',
                                image: resolved.image,
                                testCmd: resolved.testCmd,
                                env: resolved.env,
                                registryCredential: registryCredential
                            )

                            // 验证通过后，在同一个工作区打镜像（验过的 = 部署的）。
                            // PR 模式的正式分支：要等合并后复验，镜像在「合并并复验」阶段打。
                            if (needBuildOrDeploy) {
                                goImageBuild(img, imgPlan)
                                cdImageCache.record(img, imgPlan)
                                if (env.SKIP_DEPLOY != 'true') {
                                    goApiDocs(cfg)
                                }
                                // 部署阶段常换节点，工作区没有检出；把业务仓 compose 先 stash 给部署机
                                stashComposeForDeploy(img)
                            }
                        }

                        if (env.SKIP_DEPLOY != 'true') {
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

            // —— 测试分支：需要时先人工确认，再部署测试服 ——
            stage('确认测发') {
                when {
                    expression {
                        return env.SKIP_DEPLOY != 'true' &&
                            env.CD_VERIFY_OK == 'true' &&
                            env.CD_TRACK == 'test' &&
                            testConfirm
                    }
                }
                agent none
                steps {
                    script {
                        def allowed = permittedReleasers()
                        if (!allowed) {
                            error('没有可发布测试服的账号。请先在任务「项目成员」里授予测试环境发布权限。')
                        }
                        def who = timeout(time: testApprovalHours, unit: 'HOURS') {
                            input message: "确认部署 ${env.GIT_SHA} 到测试服 ${env.CD_TEST_TARGET}？\n代码作者：${displayOr(env.GIT_AUTHOR, '未知')}\n说明：${env.GIT_SUBJECT}\n有测试环境发布权限的人可点。不需要请 Abort。",
                                  ok: '发布到测试服',
                                  submitter: allowed,
                                  submitterParameter: 'TEST_APPROVER'
                        }
                        env.CD_TEST_APPROVER = displayOr(who?.toString(), '未知')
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
                agent { label "${deployLabel}" }
                options { timeout(time: 45, unit: 'MINUTES') }
                steps {
                    script {
                        env.CD_DEPLOY_TARGET = env.CD_TEST_TARGET
                        env.CD_ENV_LABEL = '测试'
                        unstashComposeForDeploy()
                        runHook(cfg, 'beforeTestDeploy')
                        imageDeploy(img, 'test')
                        runHook(cfg, 'afterTestDeploy')
                        def reuseTag = env.CD_IMAGE_REUSED == 'true' ? '｜复用镜像' : ''
                        currentBuild.displayName = "#${env.BUILD_NUMBER} 自动测试部署 ${env.GIT_SHA}"
                        currentBuild.description = "test 自动部署 ${env.CD_TEST_TARGET}${reuseTag}｜作者 ${env.GIT_AUTHOR}：${env.GIT_SUBJECT}"
                        cdNotify('testAuto', [credentialId: dingtalkCredential, project: projectName])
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
                agent { label "${deployLabel}" }
                steps {
                    script {
                        cdNotify('prPending', [credentialId: dingtalkCredential, project: projectName, prodBranch: prodBranch])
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
                agent { label "${agentLabel}" }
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
                            doVerify: verifyMergedResult,
                            img: img,
                            cfg: cfg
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
                agent { label "${deployLabel}" }
                options { timeout(time: 45, unit: 'MINUTES') }
                steps {
                    script {
                        env.CD_DEPLOY_TARGET = env.CD_TEST_TARGET
                        env.CD_ENV_LABEL = '测试'
                        unstashComposeForDeploy()
                        runHook(cfg, 'beforeTestDeploy')
                        imageDeploy(img, 'test')
                        runHook(cfg, 'afterTestDeploy')
                        env.CD_TEST_DEPLOYED = 'true'
                        def link = bytebaseMigration.descLink()
                        if (link) {
                            currentBuild.description = "待审批正式 ${env.CD_PROD_TARGET}｜${link}"
                        }
                        cdNotify('testDeployed', [credentialId: dingtalkCredential, project: projectName])
                    }
                }
            }

            stage('审批正式') {
                when {
                    expression {
                        return enableProd &&
                            env.SKIP_DEPLOY != 'true' &&
                            env.CD_VERIFY_OK == 'true' &&
                            env.CD_TRACK == 'prod' &&
                            env.CD_TEST_DEPLOYED == 'true'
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
                            image       : env.CD_PROD_IMAGE ?: '',
                            ok          : '发布正式服',
                            timeoutHours: prodApprovalHours,
                            extraNotice : extraNotice,
                        )
                        def approvedAtShort = (approved.approvedAt ?: '').toString().take(16)
                        def noteShort = prodApprovalGate.noteSummary(80)
                        currentBuild.displayName = "#${env.BUILD_NUMBER} ${env.CD_PROD_APPROVER} ${approvedAtShort} 正式发布"
                        currentBuild.description = "测发自动 / 正式 ${env.CD_PROD_APPROVER}｜发布说明：${noteShort}｜作者 ${displayOr(env.GIT_AUTHOR, '未知')}"
                    }
                }
            }

            stage('部署正式服') {
                when {
                    expression {
                        return enableProd &&
                            env.SKIP_DEPLOY != 'true' &&
                            env.CD_VERIFY_OK == 'true' &&
                            env.CD_TRACK == 'prod' &&
                            env.CD_TEST_DEPLOYED == 'true'
                    }
                }
                agent { label "${deployLabel}" }
                options { timeout(time: 45, unit: 'MINUTES') }
                steps {
                    script {
                        prodApprovalGate.assertApproved(deployStage: '部署正式服', project: projectName)
                        env.CD_DEPLOY_TARGET = env.CD_PROD_TARGET
                        env.CD_ENV_LABEL = '正式'
                        unstashComposeForDeploy()
                        runHook(cfg, 'beforeProdDeploy')
                        imageDeploy(img, 'prod')
                        runHook(cfg, 'afterProdDeploy')
                        env.CD_PROD_DEPLOYED = 'true'
                        // 配了备用环境时，等备用跑完再发一条包含两者的通知
                        if (!env.CD_BACKUP_TARGET) {
                            cdNotify('prodDeployed', [credentialId: dingtalkCredential, project: projectName])
                        }
                    }
                }
            }

            // —— 备用生产：正式成功后自动跟随；失败只告警，不阻塞发布 ——
            stage('部署备用服') {
                when {
                    expression {
                        return enableProd &&
                            env.SKIP_DEPLOY != 'true' &&
                            env.CD_VERIFY_OK == 'true' &&
                            env.CD_TRACK == 'prod' &&
                            env.CD_PROD_DEPLOYED == 'true' &&
                            env.CD_BACKUP_TARGET
                    }
                }
                agent { label "${deployLabel}" }
                options { timeout(time: 30, unit: 'MINUTES') }
                steps {
                    script {
                        catchError(buildResult: 'UNSTABLE', stageResult: 'FAILURE') {
                            env.CD_DEPLOY_TARGET = env.CD_BACKUP_TARGET
                            env.CD_ENV_LABEL = '备用'
                            unstashComposeForDeploy()
                            runHook(cfg, 'beforeBackupDeploy')
                            imageDeploy(img, 'backup')
                            runHook(cfg, 'afterBackupDeploy')
                            env.CD_BACKUP_DEPLOYED = 'true'
                        }
                        echo (env.CD_BACKUP_DEPLOYED == 'true'
                            ? "CD BACKUP OK " + env.CD_BACKUP_TARGET + " image=" + env.CD_BACKUP_IMAGE
                            : "CD BACKUP FAILED " + env.CD_BACKUP_TARGET + "（正式已发布，请人工补发备用）")
                        cdNotify('prodDeployed', [credentialId: dingtalkCredential, project: projectName])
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
                        if (env.CD_TRACK == 'prod') {
                            node("${deployLabel}") {
                                prodApprovalGate.recordResult('SUCCESS', [project: projectName, archive: true])
                            }
                        }
                    }
                }
            }
            failure {
                script {
                    echo "CD FAILED sha=${env.GIT_SHA} track=${env.CD_TRACK}"
                    node("${deployLabel}") {
                        prodApprovalGate.recordResult('FAILURE', [project: projectName, archive: true])
                        // 文案模板统一在 vars/cdNotify.groovy
                        cdNotify('failure', [credentialId: dingtalkCredential, project: projectName])
                    }
                }
            }
            aborted {
                script {
                    if (env.SKIP_DEPLOY == 'true') {
                        return
                    }
                    node("${deployLabel}") {
                        prodApprovalGate.recordResult('ABORTED', [project: projectName, archive: true])
                        cdNotify('aborted', [credentialId: dingtalkCredential, project: projectName])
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
    // 没配 HTTPS_PROXY/HTTP_PROXY 就直连，不再兜底 155:17887（代理已去掉）。
    def raw = (System.getenv('HTTPS_PROXY') ?: System.getenv('https_proxy') ?: System.getenv('HTTP_PROXY') ?: '').toString().trim()
    if (!raw) {
        return java.net.Proxy.NO_PROXY
    }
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
        cdNotify('mergeFailed', [credentialId: args.dingtalkCredential, project: args.projectName, prNumber: args.prNumber, prodBranch: args.prodBranch, reason: reason])
        error("合并 PR #${args.prNumber} 到 ${args.prodBranch} 失败：${reason}")
    }

    env.CD_MERGE_SHA = (merged.sha ?: '').toString()
    echo "merged PR #${args.prNumber} -> ${args.prodBranch} commit=${env.CD_MERGE_SHA}"

    if (env.CD_MERGE_SHA) {
        goCheckout(
            repo: args.repo,
            credentialsId: args.credentialsId,
            branch: args.prodBranch,
            headSha: env.CD_MERGE_SHA
        )
        if ((env.GIT_FULL ?: '') != env.CD_MERGE_SHA) {
            error("复验检出异常：期望 ${env.CD_MERGE_SHA}，实际 ${env.GIT_FULL}")
        }
        def src = cdSourceHash.compute(args.img)
        env.CD_SOURCE_HASH = src.hash
        def cache = cdImageCache.load()
        def mergePlan = cdImageCheck.plan(args.img, [sourceHash: src.hash, cache: cache])
        if (mergePlan.allExist) {
            env.CD_IMAGE_REUSED = 'true'
            def why = mergePlan.reuseBy == 'content-hash' ? "内容指纹 ${env.CD_SOURCE_HASH} → ${mergePlan.reusedShortSha}" : "合并提交 ${env.GIT_SHA} 所需镜像已全部存在"
            echo "[image-reuse] ${why}，跳过复验、构建与 swagger，直接同步配置并进入部署"
            cdImageCheck.applyEnv(args.img, mergePlan)
            cdImageCache.record(args.img, mergePlan)
            currentBuild.description = "PR #${args.prNumber} 已合并 ${env.GIT_SHA}｜测发 ${displayOr(env.CD_TEST_APPROVER, '未知')}｜复用镜像"
        } else {
            if (args.doVerify != false) {
                echo "复验合并结果 sha=${env.GIT_SHA}（PR 验的是 ${(env.CD_PR_VERIFIED_SHA ?: '').take(7)}，二者不同属正常）"
                goVerify(
                    checkout: false,
                    checkMigrations: false,
                    test: true,
                    image: args.image,
                    testCmd: args.testCmd,
                    env: args.envVars,
                    registryCredential: firstText(args.cfg?.registryCredential, 'volcengine-registry')
                )
                currentBuild.description = "PR #${args.prNumber} 已合并 ${env.GIT_SHA}｜测发 ${displayOr(env.CD_TEST_APPROVER, '未知')}｜复验通过"
            } else {
                echo '跳过合并后复验（verifyMergedResult=false）'
            }
            // 镜像用合并后的这份代码打：验过的 = 部署的
            goImageBuild(args.img, mergePlan)
            cdImageCache.record(args.img, mergePlan)
            if (args.cfg) {
                goApiDocs(args.cfg)
            }
        }
        stashComposeForDeploy(args.img)
    } else {
        error('没有拿到合并提交，不能打镜像')
    }
    env.CD_MERGED_VERIFY_OK = 'true'
}

/** 业务仓 compose 跟代码走；部署 agent 往往不是构建节点，必须先 stash 再 unstash。 */
def stashComposeForDeploy(Map img) {
    def cf = (img?.envs?.test?.deploy?.composeFile ?: img?.envs?.prod?.deploy?.composeFile ?: '').toString()
    if (!cf) {
        env.CD_COMPOSE_STASHED = 'false'
        return
    }
    if (!fileExists(cf)) {
        error("业务仓缺少 compose：${cf}（deploy.composeFile）")
    }
    bytebaseMigration.pack(img.project)
    stash name: 'go-image-compose', includes: cf
    env.CD_COMPOSE_STASHED = 'true'
    echo "stashed compose for deploy agents: ${cf}"
}

def unstashComposeForDeploy() {
    if (env.CD_COMPOSE_STASHED == 'true') {
        unstash 'go-image-compose'
        echo 'unstashed compose onto deploy agent'
    }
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

def runHook(Map cfg, String name) {
    if (cfg.hooks instanceof Map && cfg.hooks[name] instanceof Closure) {
        cfg.hooks[name].call()
    }
}

// 钉钉通知：文案在 vars/cdNotify.groovy，版式在 vars/dingCard.groovy。所有 CD 流水线共用，勿在此另写。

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

/** 拥有正式环境发布权限的账号：统一委托 prodApprovalGate.approvers()。 */
def permittedProdReleasers() {
    return prodApprovalGate.approvers()
}

/** 角色里有「发布正式服」权限、且范围包含本任务的用户，也允许点发布。 */
@NonCPS
def prodRoleUsers() {
    return prodApprovalGate.prodRoleUsers()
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
