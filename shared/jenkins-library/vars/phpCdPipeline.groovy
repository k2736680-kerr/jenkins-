// PHP CI/CD（单任务），骨架对齐 goCdPipeline。
//
// CI：build 节点 dockerTest（默认检查项见 phpSettings；PHP 主版本须与运行时一致）。
// CD 测试服：
//   deployMode=image（推荐，对齐 martech）：build/push 火山镜像 → 目标机 pull/compose；
//   deployMode=htdocs（旧）：SSH 更新挂载目录 + 共用 PHP 容器。
// 正式服：enableProd=true 后，同仓库镜像 SSH 到 prodHost（与测试机分离）。
// 默认不做 AI 审核。只要 CI 请用 phpPipeline。

def call(Map cfg = [:]) {
    def repo = firstText(cfg.repo, env.REPO_URL)
    def credentialsId = firstText(cfg.credentialsId, env.CRED_ID, 'github-token')
    def agentLabel = firstText(cfg.label, 'build')
    def deployLabel = firstText(cfg.deployLabel, agentLabel)
    // 按「日志无动静」计时，不是总墙钟；有新输出会重置。composer/git 大包可能静默十几分钟。
    def timeoutMin = (cfg.timeoutMinutes ?: 30) as int
    def deployTimeoutMin = (cfg.deployTimeoutMinutes ?: timeoutMin) as int
    // CI 检查项与 phpPipeline 共用 phpSettings 默认（audit / lint / phpunit / 可选静态分析）
    def resolved = phpSettings(cfg)
    def image = resolved.image
    def testCmd = resolved.testCmd
    def extraEnv = resolved.env
    def dingtalkCredential = firstText(cfg.dingtalkCredential, 'dingtalk-webhook')
    def registryCredential = firstText(cfg.registryCredential, 'volcengine-registry')
    def testBranch = firstText(cfg.testBranch, 'test')
    def prodBranch = firstText(cfg.prodBranch, 'main')
    def testDeployTarget = firstText(cfg.testDeployTarget, 'test')
    def prodDeployTarget = firstText(cfg.prodDeployTarget, 'prod')
    def projectName = firstText(cfg.projectName, 'app')
    def deployHost = firstText(cfg.deployHost, '10.0.80.214')
    def deploySshCredential = firstText(cfg.deploySshCredential, 'vega-test-ssh')
    def deployRepoPath = firstText(cfg.deployRepoPath, "/home/www-data/htdocs/${projectName}")
    def deployContainer = firstText(cfg.deployContainer, 'develoment')
    def deployContainerWorkdir = firstText(cfg.deployContainerWorkdir, "/data/${projectName}")
    def deployHealthHost = firstText(cfg.deployHealthHost, '')
    def deployHealthPath = firstText(cfg.deployHealthPath, '/')
    def deployHealthPort = firstText(cfg.deployHealthPort, '81')
    def deployPhpFpmPid = firstText(cfg.deployPhpFpmPid, '/run/php/php8.2-fpm.pid')
    def deployMode = firstText(cfg.deployMode, 'image').toLowerCase()
    def publishPort = firstText(cfg.publishPort, '8180')
    def dockerfileDir = firstText(cfg.dockerfileDir, 'docker/8.2-prod')
    def runtimeImage = firstText(cfg.runtimeImage, '')
    def skipTestDeploy = cfg.skipTestDeploy == true || cfg.skipTestDeploy?.toString() == 'true'
    def imageRepo = firstText(cfg.imageRepo, "moyoung-ap-southeast-1.cr.volces.com/service/${projectName}")
    // 配置在 stack 目录，不进镜像；默认 /data/stacks/<project>/.env
    def envFile = firstText(cfg.envFile, "/data/stacks/${projectName}/.env")
    def stackDir = firstText(cfg.stackDir, "/data/stacks/${projectName}")
    def volumeRoot = firstText(cfg.volumeRoot, "/data/volumes/${projectName}")
    def logRoot = firstText(cfg.logRoot, "/data/logs/${projectName}")
    def containerName = firstText(cfg.containerName, projectName)
    // 默认关。Laravel 项目在 Jenkinsfile 写 migrate:true，发布前用新镜像执行 migrateCmd。
    def migrate = cfg.migrate == true || cfg.migrate?.toString() == 'true'
    def migrateCmd = firstText(cfg.migrateCmd, 'php artisan migrate --force')
    // ciImage=runtime：验证用项目自己的运行镜像（先构建再验证），环境与线上一致，且不必 apt 装依赖。
    def ciImage = cfg.ciImage == true || cfg.ciImage?.toString() == 'true' || cfg.ciImage?.toString() == 'runtime'
    def ciImageFrom = firstText(cfg.ciImageFrom, 'runtime')
    // 覆盖 SSH 用户名（凭据里若仍是 kerr，可强制 deploy）
    def deploySshUser = firstText(cfg.deploySshUser, '')
    // 正式机（与测试机分离；不配则无法 enableProd）
    def prodHost = firstText(cfg.prodHost, '')
    def prodSshCredential = firstText(cfg.prodSshCredential, 'prod-deploy-ssh')
    def prodSshUser = firstText(cfg.prodSshUser, deploySshUser ?: 'deploy')
    def prodPublishPort = firstText(cfg.prodPublishPort, publishPort)
    def prodHealthHost = firstText(cfg.prodHealthHost, '')
    def prodHealthPath = firstText(cfg.prodHealthPath, deployHealthPath)
    // 正式机直连容器端口做健康检查，不走测试机那套反代容器
    def prodHealthPort = firstText(cfg.prodHealthPort, '')
    def prodEnvFile = firstText(cfg.prodEnvFile, envFile)
    def prodStackDir = firstText(cfg.prodStackDir, stackDir)
    def prodVolumeRoot = firstText(cfg.prodVolumeRoot, volumeRoot)
    def prodLogRoot = firstText(cfg.prodLogRoot, logRoot)
    def prodContainerName = firstText(cfg.prodContainerName, containerName)
    def prodMigrate = (cfg.prodMigrate == null) ? migrate : (cfg.prodMigrate == true || cfg.prodMigrate?.toString() == 'true')
    // 多环境/多架构：测试机默认宿主 arch；正式机可单独指定（如 linux/arm64），tag 带后缀防跑混
    def imagePlatform = firstText(cfg.imagePlatform, '')
    def prodImagePlatform = firstText(cfg.prodImagePlatform, imagePlatform)
    def approvalHours = (cfg.approvalHours ?: 8) as int
    def enableProd = cfg.enableProd == true || cfg.enableProd?.toString() == 'true'
    // 默认关闭。本模板主路径是 CI/CD，不用 AI；只有显式 true 才走正式审批/部署。
    def requireAiReview = cfg.requireAiReview == true || cfg.requireAiReview?.toString() == 'true'
    def notify = !(cfg.notify == false || cfg.notify?.toString() == 'false')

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
                options { timeout(time: timeoutMin, unit: 'MINUTES', activity: true) }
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
                        env.CD_PROJECT = projectName
                        // 约定：testBranch → 测试服；prodBranch → 正式服（需 enableProd）。
                        // 两者可能同名（仓库只有 main）。此时用 TARGET 参数显式区分：
                        // TARGET=prod 走正式流程（先测发、再审批、再正式）。
                        def targetParam = firstText(params['TARGET'], cfg.target).toLowerCase()
                        def wantProd = (targetParam == 'prod')
                        if (wantProd) {
                            env.CD_TRACK = 'prod'
                            env.CD_ENV_LABEL = '正式分支'
                        } else if (branchName == testBranch) {
                            env.CD_TRACK = 'test'
                            env.CD_ENV_LABEL = '测试'
                        } else if (branchName == prodBranch) {
                            env.CD_TRACK = 'prod'
                            env.CD_ENV_LABEL = '正式分支'
                        } else {
                            error("分支 ${branchName} 不在约定内（testBranch=${testBranch}, prodBranch=${prodBranch}）")
                        }

                        env.SKIP_DEPLOY = 'false'
                        env.CD_SKIP_TEST = (skipTestDeploy || !(cfg.deployHost ?: '').toString().trim()) ? 'true' : 'false'
                        if (env.CD_SKIP_TEST == 'true') { echo 'skipTestDeploy: 跳过测试服部署' }
                        env.CD_RUNTIME_IMAGE = (runtimeImage ?: '').toString()
                        if (env.CD_SKIP_TEST == 'true') { env.CD_TEST_DEPLOYED = 'true' }
                        if (env.CD_RUNTIME_IMAGE) { echo "runtimeImage=${env.CD_RUNTIME_IMAGE}" }
                        if (params['VERIFY_ONLY']?.toString() == 'true') {
                            env.SKIP_DEPLOY = 'true'
                            echo 'VERIFY_ONLY=true, skip deploy'
                        }
                        // 正式服未接线前：prod 分支只跑 CI，不发测试服/正式服
                        if (env.CD_TRACK == 'prod' && !enableProd) {
                            env.SKIP_DEPLOY = 'true'
                            echo "enableProd=false：分支 ${branchName} 只验证，不部署（正式服接线后改 true）"
                        }

                        if (requireAiReview) {
                            error('requireAiReview=true 但 phpCdPipeline 未接 AI 门禁。本项目请保持 false，走 CI（testCmd）+ CD。')
                        }

                        echo "CI start image=${image}"
                        // ciImage=runtime：先构建项目运行镜像，再在镜像里跑验证。
                        // 好处：PHP 版本/扩展与线上完全一致，且不需要 apt 装工具。
                        def useCiImage = ciImage && deployMode == 'image'
                        def ciImageTag = ''
                        if (useCiImage) {
                            ciImageTag = "${imageRepo}:ci"
                            ciImageFrom = 'runtime'
                            echo "CI 先构建运行镜像 ${ciImageTag}（验证与线上同环境）"
                            materializeVegaDockerContext(dockerfileDir)
                            withCredentials([
                                usernamePassword(credentialsId: registryCredential, usernameVariable: 'REGISTRY_USER', passwordVariable: 'REGISTRY_PASSWORD')
                            ]) {
                                withEnv([
                                    "CI_IMAGE=${ciImageTag}",
                                    "DOCKERFILE_DIR=${dockerfileDir}",
                                    "RUNTIME_IMAGE=${runtimeImage ?: ''}",
                                    "IMAGE_PLATFORM=${imagePlatform ?: prodImagePlatform ?: 'linux/arm64'}",
                                ]) {
                                    sh '''
                                        set -euo pipefail
                                        # CI 运行镜像与线上同架构/同基础层；先 login 再 pull RUNTIME_IMAGE
                                        if [ -n "${RUNTIME_IMAGE:-}" ]; then
                                          HOST="${RUNTIME_IMAGE%%/*}"
                                          echo "docker login ${HOST} (CI pull runtime)"
                                          printf '%s' "$REGISTRY_PASSWORD" | docker login "$HOST" --username "$REGISTRY_USER" --password-stdin >/dev/null
                                        fi
                                        PLATFORM_ARGS=""
                                        RUNTIME_ARGS=""
                                        PREBUILT_ARG="--build-arg PREBUILT_VENDOR=0"
                                        if [ -n "${IMAGE_PLATFORM:-}" ]; then PLATFORM_ARGS="--platform ${IMAGE_PLATFORM}"; fi
                                        if [ -n "${RUNTIME_IMAGE:-}" ]; then RUNTIME_ARGS="--build-arg RUNTIME_IMAGE=${RUNTIME_IMAGE}"; fi
                                        host_arch="$(uname -m)"
                                        need_prebuilt=0
                                        case "${IMAGE_PLATFORM:-}" in
                                          *arm64*|*aarch64*)
                                            case "${host_arch}" in aarch64|arm64) ;; *) need_prebuilt=1 ;; esac
                                            ;;
                                        esac
                                        if [ "${need_prebuilt}" = "1" ]; then
                                          if [ ! -f vendor/autoload.php ] || [ ! -f vendor/composer/installed.json ]; then
                                            echo "cross-arch: prebuild vendor on ${host_arch}"
                                            docker run --rm --network=host \
                                              -e HTTP_PROXY -e HTTPS_PROXY -e NO_PROXY \
                                              -e http_proxy="${HTTP_PROXY:-}" -e https_proxy="${HTTPS_PROXY:-}" -e no_proxy="${NO_PROXY:-}" \
                                              -e COMPOSER_ALLOW_SUPERUSER=1 \
                                              -e COMPOSER_PROCESS_TIMEOUT=900 \
                                              -v "$PWD":/app -w /app \
                                              docker.m.daocloud.io/library/composer:2 \
                                              bash -lc '
                                                set -euo pipefail
                                                composer config -g repos.packagist composer https://mirrors.aliyun.com/composer/
                                                composer config -g github-protocols https
                                                composer config -g process-timeout 900
                                                git config --global --add safe.directory /app || true
                                                composer install --no-interaction --prefer-dist --no-dev \
                                                  --optimize-autoloader --ignore-platform-reqs --no-progress
                                                test -f vendor/autoload.php
                                              '
                                          else
                                            echo "reuse existing vendor"
                                          fi
                                          PREBUILT_ARG="--build-arg PREBUILT_VENDOR=1"
                                        fi
                                        docker build --network=host ${PLATFORM_ARGS} \
                                          --build-arg HTTP_PROXY="${HTTP_PROXY:-}" \
                                          --build-arg HTTPS_PROXY="${HTTPS_PROXY:-}" \
                                          --build-arg NO_PROXY="${NO_PROXY:-}" \
                                          ${RUNTIME_ARGS} \
                                          ${PREBUILT_ARG} \
                                          -f "${DOCKERFILE_DIR}/Dockerfile" \
                                          -t "${CI_IMAGE}" .
                                    '''
                                }
                            }
                        }
                        dockerTest(
                            image: useCiImage ? ciImageTag : image,
                            testCmd: testCmd,
                            env: extraEnv,
                            entrypoint: useCiImage ? '/bin/bash' : ''
                        )
                        echo "CI passed sha=${env.GIT_SHA}"

                        writeFile file: 'artifact.txt', text: """sha=${env.GIT_SHA}
full=${env.GIT_FULL}
author=${env.GIT_AUTHOR}
branch=${env.CD_BRANCH}
track=${env.CD_TRACK}
testTarget=${env.CD_TEST_TARGET}
prodTarget=${env.CD_PROD_TARGET}
project=${projectName}
build=${env.BUILD_NUMBER}
"""
                        archiveArtifacts artifacts: 'artifact.txt', allowEmptyArchive: true
                        env.CD_VERIFY_OK = 'true'
                        echo "发布候选 ${env.GIT_SHA} track=${env.CD_TRACK} project=${projectName}"
                    }
                }
            }

            stage('自动部署测试服') {
                when {
                    expression {
                        return env.SKIP_DEPLOY != 'true' &&
                            env.CD_VERIFY_OK == 'true' &&
                            env.CD_TRACK == 'test' && env.CD_SKIP_TEST != 'true'
                    }
                }
                agent { label deployLabel }
                options { timeout(time: deployTimeoutMin, unit: 'MINUTES', activity: true) }
                steps {
                    script {
                        env.CD_DEPLOY_TARGET = env.CD_TEST_TARGET
                        runPhpTestDeploy([
                            mode             : deployMode,
                            repo             : repo,
                            credentialsId    : credentialsId,
                            host             : deployHost,
                            sshCredential    : deploySshCredential,
                            repoPath         : deployRepoPath,
                            container        : deployContainer,
                            containerWorkdir : deployContainerWorkdir,
                            healthHost       : deployHealthHost,
                            healthPath       : deployHealthPath,
                            healthPort       : deployHealthPort,
                            phpFpmPid        : deployPhpFpmPid,
                            branch           : env.CD_BRANCH,
                            imageRepo        : imageRepo,
                            registryCredential: registryCredential,
                            publishPort      : publishPort,
                            dockerfileDir    : dockerfileDir,
                            envFile          : envFile,
                            stackDir         : stackDir,
                            volumeRoot       : volumeRoot,
                            logRoot          : logRoot,
                            containerName    : containerName,
                            projectName      : projectName,
                            migrate          : migrate,
                            migrateCmd       : migrateCmd,
                            sshUserOverride  : deploySshUser,
                            imagePlatform    : imagePlatform,
                        ])
                        currentBuild.displayName = "#${env.BUILD_NUMBER} 自动测试部署 ${env.GIT_SHA}"
                        currentBuild.description = "test 自动部署 ${env.CD_TEST_TARGET}｜${deployMode}｜迁表${migrate ? '开' : '关'}｜作者 ${env.GIT_AUTHOR}：${env.GIT_SUBJECT}"
                        if (notify) {
                            safeDing(dingtalkCredential, projectName, [
                                result  : 'success',
                                envName : '测试服',
                                headline: '测试服已自动部署，验证已通过',
                                who     : displayOr(env.GIT_AUTHOR, '自动'),
                                whoLabel: '提交人',
                                rows    : [
                                    ['目标', env.CD_TEST_TARGET],
                                    ['主机', deployHost],
                                    ['方式', deployMode],
                                    ['镜像', env.CD_IMAGE ?: '-'],
                                    ['迁表', migrate ? '已执行' : '未启用'],
                                    ['分支', env.CD_BRANCH],
                                    ['版本', env.GIT_SHA],
                                    ['提交说明', env.GIT_SUBJECT],
                                ],
                                tip     : migrate ? '表已按新镜像迁移。健康检查失败只回滚镜像，不会把表降回去。' : '',
                            ])
                        }
                    }
                }
            }

            stage('部署测试服') {
                when {
                    expression {
                        return env.SKIP_DEPLOY != 'true' &&
                            env.CD_VERIFY_OK == 'true' &&
                            env.CD_TRACK == 'prod' &&
                            env.CD_SKIP_TEST != 'true'
                    }
                }
                agent { label deployLabel }
                options { timeout(time: deployTimeoutMin, unit: 'MINUTES', activity: true) }
                steps {
                    script {
                        env.CD_DEPLOY_TARGET = env.CD_TEST_TARGET
                        runPhpTestDeploy([
                            mode             : deployMode,
                            repo             : repo,
                            credentialsId    : credentialsId,
                            host             : deployHost,
                            sshCredential    : deploySshCredential,
                            repoPath         : deployRepoPath,
                            container        : deployContainer,
                            containerWorkdir : deployContainerWorkdir,
                            healthHost       : deployHealthHost,
                            healthPath       : deployHealthPath,
                            healthPort       : deployHealthPort,
                            phpFpmPid        : deployPhpFpmPid,
                            branch           : env.CD_BRANCH,
                            imageRepo        : imageRepo,
                            registryCredential: registryCredential,
                            publishPort      : publishPort,
                            dockerfileDir    : dockerfileDir,
                            envFile          : envFile,
                            stackDir         : stackDir,
                            volumeRoot       : volumeRoot,
                            logRoot          : logRoot,
                            containerName    : containerName,
                            projectName      : projectName,
                            migrate          : migrate,
                            migrateCmd       : migrateCmd,
                            sshUserOverride  : deploySshUser,
                            imagePlatform    : imagePlatform,
                        ])
                        env.CD_TEST_DEPLOYED = 'true'
                        currentBuild.displayName = "#${env.BUILD_NUMBER} 测试部署 ${env.GIT_SHA}"
                        currentBuild.description = "测试部署 ${env.CD_TEST_TARGET}｜${deployMode}｜迁表${migrate ? '开' : '关'}｜作者 ${env.GIT_AUTHOR}：${env.GIT_SUBJECT}"
                        if (notify) {
                            safeDing(dingtalkCredential, projectName, [
                                result  : 'success',
                                envName : '测试服',
                                headline: '测试服部署成功，请验收',
                                who     : displayOr(env.GIT_AUTHOR, '未知'),
                                whoLabel: '提交人',
                                rows    : [
                                    ['目标', env.CD_TEST_TARGET],
                                    ['方式', deployMode],
                                    ['镜像', env.CD_IMAGE ?: '-'],
                                    ['迁表', migrate ? '已执行' : '未启用'],
                                    ['下一目标', enableProd ? "正式服 ${env.CD_PROD_TARGET}" : '（未启用正式发布）'],
                                    ['分支', env.CD_BRANCH],
                                    ['版本', env.GIT_SHA],
                                    ['提交说明', env.GIT_SUBJECT],
                                ],
                                tip     : migrate ? '表已按新镜像迁移。健康检查失败只回滚镜像，不会把表降回去。' : '测试服已部署。验收没问题后再发布正式服。',
                            ])
                        }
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
                            (env.CD_TEST_DEPLOYED == 'true' || env.CD_SKIP_TEST == 'true')
                    }
                }
                agent none
                steps {
                    script {
                        def allowed = permittedProdReleasers()
                        if (!allowed) {
                            error('没有可批准正式发布的账号。请在任务权限里授予「正式环境发布」。')
                        }
                        def msg = "确认把 ${env.GIT_SHA}（${env.CD_BRANCH}）发布到正式环境 ${env.CD_PROD_TARGET}？\n测试服已部署。\n作者：${displayOr(env.GIT_AUTHOR, '未知')}\n说明：${env.GIT_SUBJECT}"
                        def approver = timeout(time: approvalHours, unit: 'HOURS') {
                            input message: msg,
                                  ok: '发布正式服',
                                  submitter: allowed,
                                  submitterParameter: 'PROD_APPROVER'
                        }
                        env.CD_PROD_APPROVER = displayOr(approver, '未知')
                        currentBuild.displayName = "#${env.BUILD_NUMBER} ${env.CD_PROD_APPROVER} 正式发布 ${env.GIT_SHA}"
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
                            (env.CD_TEST_DEPLOYED == 'true' || env.CD_SKIP_TEST == 'true')
                    }
                }
                agent { label deployLabel }
                options { timeout(time: deployTimeoutMin, unit: 'MINUTES', activity: true) }
                steps {
                    script {
                        if (!prodHost) {
                            error('enableProd=true 但未配置 prodHost（正式机 IP/主机名）')
                        }
                        if (deployMode != 'image') {
                            error("正式服只支持 deployMode=image，当前=${deployMode}")
                        }
                        env.CD_DEPLOY_TARGET = env.CD_PROD_TARGET
                        env.CD_ENV_LABEL = '正式'
                        // 正式机可能与测试机架构不同（如 ARM VM）：单独打平台镜像，tag 带后缀，不复用测发 amd64。
                        def prodPlat = (prodImagePlatform ?: '').toString().trim()
                        def samePlat = !prodPlat || prodPlat == (imagePlatform ?: '').toString().trim()
                        if (prodPlat) {
                            // 清掉测发留下的 amd64 tag，强制按正式平台重打
                            env.CD_IMAGE = ''
                        }
                        runPhpImageDeploy([
                            mode              : 'image',
                            repo              : repo,
                            credentialsId     : credentialsId,
                            host              : prodHost,
                            sshCredential     : prodSshCredential,
                            branch            : env.CD_BRANCH,
                            imageRepo         : imageRepo,
                            registryCredential: registryCredential,
                            publishPort       : prodPublishPort,
                            dockerfileDir     : dockerfileDir,
                            envFile           : prodEnvFile,
                            stackDir          : prodStackDir,
                            volumeRoot        : prodVolumeRoot,
                            logRoot           : prodLogRoot,
                            containerName     : prodContainerName,
                            projectName       : projectName,
                            migrate           : prodMigrate,
                            migrateCmd        : migrateCmd,
                            sshUserOverride   : prodSshUser,
                            healthHost        : prodHealthHost,
                            healthPath        : prodHealthPath,
                            healthPort        : prodHealthPort,
                            container         : '',
                            imagePlatform     : prodPlat,
                            // 同平台才可复用测发镜像；跨架构必须重打
                            skipBuild         : samePlat && env.CD_SKIP_TEST != 'true',
                        ])
                        env.CD_PROD_DEPLOYED = 'true'
                        currentBuild.displayName = "#${env.BUILD_NUMBER} 正式部署 ${env.GIT_SHA}"
                        currentBuild.description = "正式 ${env.CD_PROD_TARGET}｜${prodHost}:${prodPublishPort}｜迁表${prodMigrate ? '开' : '关'}｜批准 ${displayOr(env.CD_PROD_APPROVER, '未知')}｜作者 ${displayOr(env.GIT_AUTHOR, '未知')}：${env.GIT_SUBJECT}"
                        if (notify) {
                            safeDing(dingtalkCredential, projectName, [
                                result  : 'success',
                                envName : '正式服',
                                headline: '正式服部署成功',
                                who     : displayOr(env.CD_PROD_APPROVER, displayOr(env.GIT_AUTHOR, '未知')),
                                whoLabel: '批准人',
                                rows    : [
                                    ['目标', env.CD_PROD_TARGET],
                                    ['主机', prodHost],
                                    ['端口', prodPublishPort],
                                    ['镜像', env.CD_IMAGE ?: '-'],
                                    ['迁表', prodMigrate ? '已执行' : '未启用'],
                                    ['分支', env.CD_BRANCH],
                                    ['版本', env.GIT_SHA],
                                    ['提交说明', env.GIT_SUBJECT],
                                ],
                                tip     : '正式发布走独立端口，不会改宿主机 nginx:80 / 宝塔站点。回滚只换镜像，库表迁移不自动撤销。',
                            ])
                        }
                    }
                }
            }
        }
        post {
            success {
                script {
                    if (env.SKIP_DEPLOY == 'true') {
                        echo "phpCd SUCCESS verify-only, skip deploy project=${projectName} sha=${env.GIT_SHA} track=${env.CD_TRACK}"
                    } else {
                        echo "phpCd SUCCESS project=${projectName} sha=${env.GIT_SHA} track=${env.CD_TRACK} migrate=${migrate}"
                    }
                }
            }
            failure {
                echo "phpCd FAILED project=${projectName} sha=${env.GIT_SHA}"
                script {
                    // 以前要求 CD_VERIFY_OK=true 才通知 → CI 失败（如 audit）反而不发群。对齐 goCd：失败都通知。
                    if (!notify) {
                        return
                    }
                    def ciOk = env.CD_VERIFY_OK == 'true'
                    node(deployLabel) {
                        safeDing(dingtalkCredential, projectName, [
                            result  : 'fail',
                            envName : ciOk ? (env.CD_ENV_LABEL ?: '测试服') : 'CI',
                            headline: !ciOk ? 'CI 未通过，未部署测试服' : (env.CD_TEST_DEPLOYED == 'true' ? '正式服还没接线，测试服已经部署' : '测试服部署失败，请看构建日志'),
                            who     : displayOr(env.GIT_AUTHOR, '未知'),
                            whoLabel: '提交人',
                            rows    : [
                                ['分支', env.CD_BRANCH ?: ''],
                                ['版本', env.GIT_SHA ?: ''],
                                ['提交说明', env.GIT_SUBJECT ?: ''],
                                ['阶段', ciOk ? '部署' : '验证'],
                                ['迁表', migrate ? '已启用' : '未启用'],
                            ],
                            tip     : !ciOk ? '请先看验证阶段日志。' : (env.CD_TEST_DEPLOYED == 'true' ? '测试服不用重发。正式服接线前请保持 enableProd:false。' : '迁表失败则没有切换容器。健康检查失败会回滚镜像，数据库迁移不会自动撤销。'),
                        ])
                    }
                }
            }
            aborted {
                script {
                    if (!notify || env.SKIP_DEPLOY == 'true') {
                        echo "phpCd ABORTED skip notify project=${projectName} sha=${env.GIT_SHA}"
                        return
                    }
                    node(deployLabel) {
                        safeDing(dingtalkCredential, projectName, [
                            result  : 'cancel',
                            envName : env.CD_ENV_LABEL ?: '测试服',
                            headline: '已取消，没有继续发布',
                            who     : displayOr(env.GIT_AUTHOR, '未知'),
                            whoLabel: '提交人',
                            rows    : [
                                ['分支', env.CD_BRANCH ?: ''],
                                ['版本', env.GIT_SHA ?: ''],
                                ['提交说明', env.GIT_SUBJECT ?: ''],
                            ],
                            tip     : '这次没有继续发布。需要的话重新跑流水线。',
                        ])
                    }
                }
            }
        }
    }
}

/** 测试服发布入口：image（火山镜像）或 htdocs（旧挂载）。 */
def runPhpTestDeploy(Map d) {
    def mode = (d.mode ?: 'image').toString().toLowerCase()
    if (mode == 'htdocs') {
        if (d.migrate == true || d.migrate?.toString() == 'true') {
            echo 'WARN: deployMode=htdocs 不会执行 migrate。要迁表请改 deployMode=image'
        }
        runPhpHtdocsDeploy(d)
        return
    }
    if (mode != 'image') {
        error("未知 deployMode=${mode}，仅支持 image / htdocs")
    }
    runPhpImageDeploy(d)
}

/** build/push 火山镜像，再 SSH 到测试机 pull + compose（对齐 martech）。 */
def runPhpImageDeploy(Map d) {
    def host = (d.host ?: '').toString().trim()
    def cred = (d.sshCredential ?: '').toString().trim()
    def imageRepo = (d.imageRepo ?: '').toString().trim()
    def registryCredential = (d.registryCredential ?: 'volcengine-registry').toString().trim()
    def dockerfileDir = (d.dockerfileDir ?: 'docker/8.2-prod').toString().trim()
    def publishPort = (d.publishPort ?: '8180').toString().trim()
    def envFile = (d.envFile ?: '').toString().trim()
    def projectName = (d.projectName ?: 'app').toString().trim()
    def stackDir = (d.stackDir ?: "/data/stacks/${projectName}").toString().trim()
    def volumeRoot = (d.volumeRoot ?: "/data/volumes/${projectName}").toString().trim()
    def logRoot = (d.logRoot ?: "/data/logs/${projectName}").toString().trim()
    def containerName = (d.containerName ?: projectName).toString().trim()
    def migrateFlag = (d.migrate == true || d.migrate?.toString() == 'true') ? '1' : '0'
    def migrateCmd = (d.migrateCmd ?: 'php artisan migrate --force').toString()
    def healthHost = (d.healthHost ?: '').toString().trim()
    def healthPath = (d.healthPath ?: '/').toString().trim()
    def proxyPort = (d.healthPort ?: '').toString().trim()
    // 显式传 container:'' 表示不做反代热补丁（正式机独立端口）；未传则默认测试机 develoment
    def proxyContainer = d.containsKey('container') ? (d.container ?: '').toString().trim() : 'develoment'
    // 已在本流水线 build/push 过同 tag（正式前先测发）时可 skipBuild，只 SSH pull/compose
    def skipBuild = d.skipBuild == true || d.skipBuild?.toString() == 'true'
    def imagePlatform = (d.imagePlatform ?: '').toString().trim()
    def hostGateway = (d.hostGateway ?: env.CD_HOST_GATEWAY ?: '').toString().trim()
    def legacyContainers = (d.legacyContainers ?: env.CD_LEGACY_CONTAINERS ?: '').toString().trim()
    def allowNoRollback = (d.allowNoRollbackFirstRun == true || d.allowNoRollbackFirstRun?.toString() == 'true' || env.CD_ALLOW_NO_ROLLBACK == 'true') ? '1' : '0'
    def registryHost = (d.registryHost ?: env.CD_REGISTRY_HOST ?: 'moyoung-cn-guangzhou.cr.volces.com').toString().trim()
    if (!host || !cred || !imageRepo) {
        error('image 部署需要 deployHost / deploySshCredential / imageRepo')
    }

    // 部署节点可能与验证节点不同，重新检出业务代码。
    // 不要用 goCheckout 的全量 heads+PR refspec：agent 抖动时 git fetch --tags/PR 会挂死。
    def deployBranch = (d.branch ?: env.CD_BRANCH ?: 'main').toString().trim()
    def deploySha = (env.GIT_FULL ?: '').toString().trim()
    if (!deploySha) {
        error('GIT_FULL 为空，无法在部署节点检出')
    }
    checkout([
        $class           : 'GitSCM',
        branches         : [[name: deploySha]],
        extensions       : [
            [$class: 'CloneOption', shallow: true, depth: 50, noTags: true, timeout: 20, honorRefspec: true],
            [$class: 'CheckoutOption', timeout: 20],
        ],
        userRemoteConfigs: [[
            url          : d.repo,
            credentialsId: d.credentialsId,
            refspec      : "+refs/heads/${deployBranch}:refs/remotes/origin/${deployBranch}",
        ]],
    ])
    def imageTag = (env.GIT_SHA ?: '').toString().trim()
    if (!imageTag) {
        error('GIT_SHA 为空，无法打镜像 tag')
    }
    // tag 必须每版唯一：提交号相同但镜像内容可能变了（例如改容器入口），
    // 只按提交号打 tag 会命中测试机上的旧层，导致"本地有就跳过"或被迫每次重拉。
    // 格式：<sha>-b<构建号>[-<平台>]，如 b3c3ab6-b38-linux-arm64。
    def buildNo = (env.BUILD_NUMBER ?: '').toString().trim()
    def versionTag = imageTag + (buildNo ? "-b${buildNo}" : '')
    def platformSuffix = ''
    if (imagePlatform) {
        platformSuffix = '-' + imagePlatform.replaceAll('/', '-')
    }
    def fullImage = (env.CD_IMAGE ?: '').toString().trim()
    if (!fullImage || platformSuffix) {
        fullImage = "${imageRepo}:${versionTag}${platformSuffix}"
    }
    env.CD_IMAGE = fullImage
    // 同时给一个稳定别名，方便人工排查/回滚时按提交号找镜像（不用于部署）
    env.CD_IMAGE_ALIAS = "${imageRepo}:${imageTag}"

    if (skipBuild) {
        echo "skipBuild=true，复用已推送镜像 ${fullImage}"
    } else {
        materializeVegaDockerContext(dockerfileDir)
        echo "build/push ${fullImage} platform=${imagePlatform ?: 'host-default'}"
        withCredentials([
            usernamePassword(credentialsId: registryCredential, usernameVariable: 'REGISTRY_USER', passwordVariable: 'REGISTRY_PASSWORD')
        ]) {
            withEnv([
                "FULL_IMAGE=${fullImage}",
                "DOCKERFILE_DIR=${dockerfileDir}",
                "IMAGE_PLATFORM=${imagePlatform ?: ''}",
                "RUNTIME_IMAGE=${env.CD_RUNTIME_IMAGE ?: ''}",
                // 跨架构时在宿主机原生 arch 预装 vendor，避免 qemu 里 composer/GitHub 超时
                "COMPOSER_BUILD_IMAGE=${firstText(d.composerBuildImage, 'docker.m.daocloud.io/library/composer:2')}",
            ]) {
                sh '''
                    set -euo pipefail
                    PLATFORM_ARGS=""
                    PREBUILT_ARGS="--build-arg PREBUILT_VENDOR=0"
                    RUNTIME_IMAGE_ARGS=""
                    if [ -n "${RUNTIME_IMAGE:-}" ]; then RUNTIME_IMAGE_ARGS="--build-arg RUNTIME_IMAGE=${RUNTIME_IMAGE}"; fi
                    # 构建机不直连外网：composer / apt 出网走 155 代理
                    PROXY_ARGS="--build-arg HTTP_PROXY=${HTTP_PROXY:-} --build-arg HTTPS_PROXY=${HTTPS_PROXY:-} --build-arg NO_PROXY=${NO_PROXY:-}"
                    if [ -n "${HTTP_PROXY:-}" ]; then
                      echo "build via proxy ${HTTP_PROXY}"
                    else
                      echo "WARN: 构建环境没有 HTTP_PROXY，composer 拉包可能超时"
                    fi

                    host_arch="$(uname -m)"
                    need_prebuilt=0
                    if [ -n "${IMAGE_PLATFORM:-}" ]; then
                      case "${IMAGE_PLATFORM}" in
                        *arm64*|*aarch64*)
                          case "${host_arch}" in aarch64|arm64) ;; *) need_prebuilt=1 ;; esac
                          ;;
                        *amd64*|*x86_64*)
                          case "${host_arch}" in x86_64|amd64) ;; *) need_prebuilt=1 ;; esac
                          ;;
                        *) need_prebuilt=1 ;;
                      esac
                    fi

                    if [ "${need_prebuilt}" = "1" ]; then
                      echo "cross-arch ${IMAGE_PLATFORM} on ${host_arch}: prebuild vendor on host, skip composer under qemu"
                      # 不删已有 vendor：只在没有现成依赖时预装，避免每次全量重下
                      if [ ! -f vendor/autoload.php ] || [ ! -f vendor/composer/installed.json ]; then
                        echo "vendor missing, prebuilding on native arch"
                        docker run --rm --network=host \
                          -e HTTP_PROXY -e HTTPS_PROXY -e NO_PROXY \
                          -e http_proxy="${HTTP_PROXY:-}" -e https_proxy="${HTTPS_PROXY:-}" -e no_proxy="${NO_PROXY:-}" \
                          -e COMPOSER_ALLOW_SUPERUSER=1 \
                          -e COMPOSER_PROCESS_TIMEOUT=900 \
                          -v "$PWD":/app -w /app \
                          "${COMPOSER_BUILD_IMAGE}" \
                          bash -lc '
                            set -euo pipefail
                            composer config -g repos.packagist composer https://mirrors.aliyun.com/composer/
                            composer config -g github-protocols https
                            composer config -g process-timeout 900
                            git config --global --add safe.directory /app || true
                            composer install --no-interaction --prefer-dist --no-dev \
                              --optimize-autoloader --ignore-platform-reqs --no-progress
                            test -f vendor/autoload.php
                          '
                      else
                        echo "reuse existing vendor"
                      fi
                      PREBUILT_ARGS="--build-arg PREBUILT_VENDOR=1"
                      vendor_size=$(du -sh vendor 2>/dev/null | cut -f1 || echo unknown)
                      echo "prebuilt vendor ready: ${vendor_size}"
                    fi

                    # 先 login：FROM RUNTIME_IMAGE / push 都需要仓库凭证
                    HOST="${FULL_IMAGE%%/*}"
                    if [ -n "${RUNTIME_IMAGE:-}" ]; then HOST="${RUNTIME_IMAGE%%/*}"; fi
                    echo "docker login ${HOST} (before build/push)"
                    printf '%s' "$REGISTRY_PASSWORD" | docker login "$HOST" --username "$REGISTRY_USER" --password-stdin >/dev/null

                    # set -u 下空变量会直接失败，必须给默认值
                    if [ -n "${IMAGE_PLATFORM:-}" ]; then
                      PLATFORM_ARGS="--platform ${IMAGE_PLATFORM}"
                      echo "build platform ${IMAGE_PLATFORM} image ${FULL_IMAGE} prebuilt=${need_prebuilt}"
                      # 跨架构需要 buildx；无 buildx 时退回 docker build --platform（需宿主已注册 binfmt）
                      if docker buildx version >/dev/null 2>&1; then
                        docker buildx build --network=host --load ${PLATFORM_ARGS} ${PROXY_ARGS} ${RUNTIME_IMAGE_ARGS} ${PREBUILT_ARGS} \
                          -f "${DOCKERFILE_DIR}/Dockerfile" -t "${FULL_IMAGE}" .
                      else
                        docker build --network=host ${PLATFORM_ARGS} ${PROXY_ARGS} ${RUNTIME_IMAGE_ARGS} ${PREBUILT_ARGS} \
                          -f "${DOCKERFILE_DIR}/Dockerfile" -t "${FULL_IMAGE}" .
                      fi
                    else
                      echo "docker build ${FULL_IMAGE}"
                      docker build --network=host ${PROXY_ARGS} ${RUNTIME_IMAGE_ARGS} ${PREBUILT_ARGS} \
                        -f "${DOCKERFILE_DIR}/Dockerfile" -t "${FULL_IMAGE}" .
                    fi
                    echo "docker push ${FULL_IMAGE}"
                    docker push "${FULL_IMAGE}"
                '''
            }
        }
    }

    def remoteScript = libraryResource('php/image-deploy.sh')
    writeFile file: 'php-image-deploy.sh', text: remoteScript
    sh 'chmod +x php-image-deploy.sh'
    try {
        writeFile file: 'docker-compose.tpl.yaml', text: libraryResource('php/docker-compose.tpl.yaml')
    } catch (Throwable t) {
        writeFile file: 'docker-compose.tpl.yaml', text: libraryResource('vega-server/docker/8.5-fpm/docker-compose.tpl.yaml')
    }
    def sshUserOverride = (d.sshUserOverride ?: '').toString().trim()
    withCredentials([
        sshUserPrivateKey(credentialsId: cred, keyFileVariable: 'SSH_KEY', usernameVariable: 'SSH_USER'),
        usernamePassword(credentialsId: registryCredential, usernameVariable: 'REGISTRY_USER', passwordVariable: 'REGISTRY_PASSWORD')
    ]) {
        withEnv([
            "DEPLOY_HOST=${host}",
            "HOST_GATEWAY=${hostGateway}",
            "LEGACY_CONTAINERS=${legacyContainers}",
            "ALLOW_NO_ROLLBACK=${allowNoRollback}",
            "REGISTRY_HOST=${registryHost}",
            "DEPLOY_SSH_USER_OVERRIDE=${sshUserOverride}",
            "FULL_IMAGE=${fullImage}",
            "PUBLISH_PORT=${publishPort}",
            "ENV_FILE=${envFile}",
            "PROJECT=${projectName}",
            "STACK=${stackDir}",
            "VOLUME_ROOT=${volumeRoot}",
            "LOG_ROOT=${logRoot}",
            "CONTAINER_NAME=${containerName}",
            "MIGRATE=${migrateFlag}",
            "MIGRATE_CMD=${migrateCmd}",
            "HEALTH_HOST=${healthHost}",
            "HEALTH_PATH=${healthPath}",
            "PROXY_PORT=${proxyPort}",
            "PROXY_CONTAINER=${proxyContainer}",
        ]) {
            sh '''
                set -euo pipefail
                REMOTE_USER="${DEPLOY_SSH_USER_OVERRIDE:-$SSH_USER}"
                if [ -z "$REMOTE_USER" ]; then REMOTE_USER="$SSH_USER"; fi
                echo "ssh as ${REMOTE_USER}@${DEPLOY_HOST}"
                umask 077
                envfile=$(mktemp)
                trap 'rm -f "$envfile"' EXIT
                {
                  printf "IMAGE=%s\\n" "$FULL_IMAGE"
                  printf "PUBLISH_PORT=%s\\n" "$PUBLISH_PORT"
                  printf "HEALTH_HOST=%s\\n" "$HEALTH_HOST"
                  printf "HEALTH_PATH=%s\\n" "$HEALTH_PATH"
                  printf "PROXY_PORT=%s\\n" "${PROXY_PORT:-}"
                  printf "ENV_FILE=%s\\n" "$ENV_FILE"
                  printf "PROJECT=%s\\n" "$PROJECT"
                  printf "STACK=%s\\n" "$STACK"
                  printf "VOLUME_ROOT=%s\\n" "$VOLUME_ROOT"
                  printf "LOG_ROOT=%s\\n" "$LOG_ROOT"
                  printf "CONTAINER_NAME=%s\\n" "$CONTAINER_NAME"
                  printf "MIGRATE=%s\\n" "$MIGRATE"
                  printf "MIGRATE_CMD=\\"%s\\"\\n" "$MIGRATE_CMD"
                  printf "PROXY_CONTAINER=%s\\n" "${PROXY_CONTAINER:-}"
                  printf "REGISTRY_USER=%s\\n" "$REGISTRY_USER"
                  printf "REGISTRY_PASSWORD=%s\\n" "$REGISTRY_PASSWORD"
                } > "$envfile"
                scp -i "$SSH_KEY" -o StrictHostKeyChecking=accept-new -o IdentitiesOnly=yes \
                  php-image-deploy.sh "${REMOTE_USER}@${DEPLOY_HOST}:/tmp/php-image-deploy.sh"
                scp -i "$SSH_KEY" -o StrictHostKeyChecking=accept-new -o IdentitiesOnly=yes \
                  docker-compose.tpl.yaml "${REMOTE_USER}@${DEPLOY_HOST}:/tmp/docker-compose.tpl.yaml"
                scp -i "$SSH_KEY" -o StrictHostKeyChecking=accept-new -o IdentitiesOnly=yes \
                  "$envfile" "${REMOTE_USER}@${DEPLOY_HOST}:/tmp/php-deploy.env"
                ssh -i "$SSH_KEY" -o StrictHostKeyChecking=accept-new -o IdentitiesOnly=yes \
                  "${REMOTE_USER}@${DEPLOY_HOST}" \
                  'chmod +x /tmp/php-image-deploy.sh && set -a && . /tmp/php-deploy.env && set +a && bash /tmp/php-image-deploy.sh; ec=$?; rm -f /tmp/php-deploy.env; exit $ec'
            '''
        }
    }
}

/** r18：业务仓优先；缺省从 php/ 或 vega-server/<dir>/ 兜底。 */
def materializeVegaDockerContext(String dockerfileDir) {
    def rels = [
        'Dockerfile',
        'start-container',
        'fatal-watchdog',
        'supervisord.conf',
        'php-fpm.conf',
        'nginx.conf',
        'default.conf',
    ]
    rels.each { name ->
        def dest = "${dockerfileDir}/${name}"
        def text = null
        try { text = libraryResource("vega-server/${dockerfileDir}/${name}") } catch (Throwable t0) {
            try { text = libraryResource("php/${name}") } catch (Throwable t1) { text = null }
        }
        // Dockerfile 与入口脚本：库有定稿则覆盖业务仓旧副本
        // 其它文件：业务仓已有则保留
        if ((name == 'Dockerfile' || name == 'start-container' || name == 'fatal-watchdog') && text) {
            writeFile file: dest, text: text
            echo "seeded library (force): ${dest}"
            return
        }
        if (fileExists(dest)) {
            echo "keep business-repo: ${dest}"
            return
        }
        if (!text) {
            if (name == 'Dockerfile') { error("缺少 Dockerfile：业务仓与共享库都没有 ${dest}") }
            echo "skip missing resource ${name}"
            return
        }
        writeFile file: dest, text: text
        echo "seeded library: ${dest}"
    }
    if (!fileExists('.dockerignore')) {
        try {
            writeFile file: '.dockerignore', text: libraryResource('php/.dockerignore')
        } catch (Throwable t) {
            try {
                writeFile file: '.dockerignore', text: libraryResource("vega-server/${dockerfileDir}/.dockerignore")
            } catch (Throwable t2) { echo 'no .dockerignore in library' }
        }
    }
    // 业务仓 .dockerignore 常排除 vendor；预装依赖必须能进构建上下文
    def ignoreText = fileExists('.dockerignore') ? readFile('.dockerignore') : ''
    if (!ignoreText.contains('!/vendor')) {
        ignoreText = ignoreText + """
# prebuilt vendor must enter the image
!vendor
!vendor/**
!/vendor
!/vendor/**
"""
        writeFile file: '.dockerignore', text: ignoreText
        echo 'dockerignore: re-include vendor'
    }
    sh "chmod +x '${dockerfileDir}/start-container' '${dockerfileDir}/fatal-watchdog' || true"
}

/** SSH 到测试机，按 htdocs 挂载 + Docker PHP 容器约定发布。 */
def runPhpHtdocsDeploy(Map d) {
    def host = (d.host ?: '').toString().trim()
    def cred = (d.sshCredential ?: '').toString().trim()
    if (!host || !cred) {
        error('deployHost / deploySshCredential 不能为空')
    }
    def scriptText = phpDeployScript()
    writeFile file: 'php-htdocs-deploy.sh', text: scriptText
    sh 'chmod +x php-htdocs-deploy.sh'
    withCredentials([
        sshUserPrivateKey(credentialsId: cred, keyFileVariable: 'SSH_KEY', usernameVariable: 'SSH_USER')
    ]) {
        withEnv([
            "DEPLOY_HOST=${host}",
            "HOST_GATEWAY=${hostGateway}",
            "LEGACY_CONTAINERS=${legacyContainers}",
            "ALLOW_NO_ROLLBACK=${allowNoRollback}",
            "REGISTRY_HOST=${registryHost}",
            "DEPLOY_REPO_PATH=${d.repoPath ?: ''}",
            "DEPLOY_CONTAINER=${d.container ?: 'develoment'}",
            "DEPLOY_CONTAINER_WORKDIR=${d.containerWorkdir ?: ''}",
            "DEPLOY_HEALTH_HOST=${d.healthHost ?: ''}",
            "DEPLOY_HEALTH_PATH=${d.healthPath ?: '/'}",
            "DEPLOY_HEALTH_PORT=${d.healthPort ?: '81'}",
            "DEPLOY_PHP_FPM_PID=${d.phpFpmPid ?: '/run/php/php8.2-fpm.pid'}",
            "DEPLOY_BRANCH=${d.branch ?: env.CD_BRANCH ?: 'main'}",
            "DEPLOY_PROJECT=${env.CD_PROJECT ?: 'app'}",
        ]) {
            sh '''
                set -euo pipefail
                chmod 600 "$SSH_KEY"
                ssh -i "$SSH_KEY" \
                  -o IdentitiesOnly=yes \
                  -o StrictHostKeyChecking=accept-new \
                  -o BatchMode=yes \
                  "${SSH_USER}@${DEPLOY_HOST}" \
                  "GIT_FULL='${GIT_FULL}' GIT_SHA='${GIT_SHA}' BRANCH='${DEPLOY_BRANCH}' \
                   PROJECT='${DEPLOY_PROJECT}' \
                   REPO_PATH='${DEPLOY_REPO_PATH}' CONTAINER='${DEPLOY_CONTAINER}' \
                   CONTAINER_WORKDIR='${DEPLOY_CONTAINER_WORKDIR}' \
                   HEALTH_HOST='${DEPLOY_HEALTH_HOST}' HEALTH_PATH='${DEPLOY_HEALTH_PATH}' \
                   HEALTH_PORT='${DEPLOY_HEALTH_PORT}' PHP_FPM_PID='${DEPLOY_PHP_FPM_PID}' \
                   bash -s" < php-htdocs-deploy.sh
            '''
        }
    }
}

def phpDeployScript() {
    return '''#!/bin/bash
set -euo pipefail
REPO_PATH="${REPO_PATH:?REPO_PATH required}"
CONTAINER="${CONTAINER:-develoment}"
CONTAINER_WORKDIR="${CONTAINER_WORKDIR:?CONTAINER_WORKDIR required}"
BRANCH="${BRANCH:-main}"
PROJECT="${PROJECT:-app}"
GIT_FULL="${GIT_FULL:?GIT_FULL required}"
GIT_SHA="${GIT_SHA:-$GIT_FULL}"
HEALTH_HOST="${HEALTH_HOST:-}"
HEALTH_PATH="${HEALTH_PATH:-/}"
HEALTH_PORT="${HEALTH_PORT:-81}"
PHP_FPM_PID="${PHP_FPM_PID:-/run/php/php8.2-fpm.pid}"
STATE_DIR="${HOME}/cd-baselines/${PROJECT}"
STATE="${STATE_DIR}/current-sha.txt"

echo "php-htdocs-deploy sha=${GIT_SHA} repo=${REPO_PATH} container=${CONTAINER}"
sudo -n true
mkdir -p "$STATE_DIR"

# 发布前记下当前版本，失败可回滚（测试服不打镜像，用 git SHA 找回）
PREV=""
if [ -f "$STATE" ]; then
  PREV="$(tr -d "[:space:]" < "$STATE")"
fi
if [ -z "$PREV" ]; then
  PREV="$(sudo -n -u www-data git -C "$REPO_PATH" rev-parse HEAD 2>/dev/null || true)"
fi
echo "previous=${PREV:-none}"

checkout_sha() {
  local sha="$1"
  sudo -n -u www-data bash -lc "
    set -euo pipefail
    cd '$REPO_PATH'
    git fetch --prune origin
    git rev-parse --verify '${sha}^{commit}' >/dev/null
    git checkout -B '$BRANCH' '$sha'
    git reset --hard '$sha'
    git rev-parse --short HEAD
    git log -1 --oneline
  "
}

composer_and_reload() {
  # 测试机 PHP 常低于 CI 镜像（如 8.2 vs lock 里 8.4 依赖），部署忽略 php/扩展平台约束
  sudo -n docker exec -u www-data -w "$CONTAINER_WORKDIR" "$CONTAINER" bash -lc '
    set -euo pipefail
    composer install --no-interaction --prefer-dist --no-progress --no-dev \
      --ignore-platform-req=php --ignore-platform-req=ext-imagick --ignore-platform-req=ext-grpc || \
    composer install --no-interaction --prefer-dist --no-progress \
      --ignore-platform-req=php --ignore-platform-req=ext-imagick --ignore-platform-req=ext-grpc
    if command -v php >/dev/null; then
      php artisan optimize:clear || true
      php artisan config:cache || true
      php artisan route:cache || true
      php artisan view:cache || true
    fi
  '
  if PID="$(sudo -n docker exec "$CONTAINER" cat "$PHP_FPM_PID" 2>/dev/null)" && [ -n "$PID" ]; then
    sudo -n docker exec "$CONTAINER" kill -USR2 "$PID"
    echo "php-fpm reloaded pid=$PID"
  else
    echo "WARN: php-fpm reload failed, restart container"
    sudo -n docker restart "$CONTAINER"
    sleep 3
  fi
}

health_ok() {
  if [ -z "$HEALTH_HOST" ]; then
    return 0
  fi
  local code
  code="$(curl -s -o /dev/null -w "%{http_code}" -H "Host: ${HEALTH_HOST}" "http://127.0.0.1:${HEALTH_PORT}${HEALTH_PATH}" || true)"
  echo "health_http=${code}"
  case "$code" in
    200|301|302) return 0 ;;
    *) return 1 ;;
  esac
}

checkout_sha "$GIT_FULL"
composer_and_reload

if health_ok; then
  printf "%s\n" "$GIT_FULL" > "$STATE"
  echo "DEPLOY_OK ${GIT_SHA} saved ${STATE}"
  exit 0
fi

echo "ERROR: health check failed after deploy ${GIT_SHA}" >&2
if [ -n "$PREV" ] && [ "$PREV" != "$GIT_FULL" ]; then
  echo "ROLLBACK to ${PREV}"
  checkout_sha "$PREV" || true
  composer_and_reload || true
  if health_ok; then
    printf "%s\n" "$PREV" > "$STATE"
    echo "ROLLBACK_OK previous=${PREV}"
  else
    echo "ROLLBACK_HEALTH_STILL_BAD previous=${PREV}" >&2
  fi
else
  echo "ROLLBACK_SKIPPED (no previous sha)" >&2
fi
exit 1
'''
}

def safeDing(String credentialId, String projectName, Map opts) {
    try {
        def card = [:]
        card.putAll(opts ?: [:])
        card.credentialId = credentialId
        card.project = projectName
        dingCard(card)
    } catch (Throwable t) {
        echo "ding notify skipped: ${t}"
    }
}

def permittedProdReleasers() {
    def text = (env.PROD_RELEASERS ?: 'admin').toString().trim()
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
        if (text) {
            return text
        }
    }
    return ''
}
