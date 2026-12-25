// 基础设施 / 中间件 compose 栈发布（单环境：生产环境）。
//   获取发布版本 → 构建验证（打镜像推仓库，官方镜像则跳过）→ 发布审批 → 部署生产 → 结果校验
//
// 规则：
//   - 镜像一律在 build 节点打，不在目标机打；正式镜像在发布审批之前打好，审批后只拉取。
//   - compose 跟代码走：业务仓 composeFile；官方镜像项目把 compose 写在 Jenkinsfile 的 composeText 里。
//   - 发布说明必填，审批走 prodApprovalGate，审计和 post 结果与业务项目一致。
//
// 用法（bytebase 示例）：
//   composeStackPipeline(
//       projectName   : 'bytebase',
//       host          : '10.0.30.155',
//       sshUser       : 'hadoop',
//       sshCredential : 'martech-test-ssh',
//       source        : [repo: 'https://github.com/Ad-Quanta/bytebase.git', branch: 'main'],
//       images        : [[var: 'BYTEBASE_IMAGE', repo: 'moyoung-cn-guangzhou.cr.volces.com/service/bytebase',
//                         dockerfile: 'docker/Dockerfile', buildArgs: ['VERSION': '{sha}', 'GIT_COMMIT': '{sha}']]],
//       composeFile   : 'docker/docker-compose.yaml',
//       envFile       : true,
//   )
//
// 字段：
//   projectName / host / sshUser / sshPort / sshCredential / stackDir（默认 /data/stacks/<项目>）
//   label            构建节点，默认 build
//   source           [repo, branch, credentialsId(github-token), submodules]；官方镜像项目不写
//   images[]         [var, repo, dockerfile, context, buildArgs{ {sha} 会替换成完整 commit }] 要构建的镜像
//                    或 [var, image] 官方镜像（不构建）；可选 placeholder: '__IMAGE__' 用 sed 替换 compose 里的占位符
//   composeFile      业务仓里的 compose 路径；或 composeText（直接给内容，写成 docker-compose.yaml）
//   envFile          true：compose 命令加 --env-file .env，并要求目标机 stackDir/.env 已存在
//   composeCmd       默认 docker compose；jumpserver 用 'bash compose.sh'
//   pullServices     只 pull 这些服务（默认全部）
//   remotePre        部署前在目标机 stackDir 下先跑的脚本（字符串）
//   files            [文件名: 内容] 在 Jenkinsfile 里直接给的小文件（写到工作区）
//   extraFiles[]     [src, dst] 额外要上传到 stackDir 的文件（相对路径，src 可以是 files 里的名字）
//   registryCredential / registryHost  默认 volcengine-registry / 镜像仓库域名
//   timeoutMinutes   默认 60；approvalHours 默认 24
//   approvalNotice   审批弹窗追加提示
//   ops              [configFile: '.env'] 写入「运维」「配置文件」页面要用的目标机信息；不写则不记录
//   keepBuilds       默认 20

def call(Map cfg) {
    def project = (cfg.projectName ?: '').toString().trim()
    if (!project) {
        error('composeStackPipeline：缺少 projectName')
    }
    def host = (cfg.host ?: '').toString().trim()
    def sshUser = (cfg.sshUser ?: 'hadoop').toString()
    def sshPort = (cfg.sshPort ?: '22').toString()
    def sshCredential = (cfg.sshCredential ?: '').toString()
    def stackDir = (cfg.stackDir ?: "/data/stacks/${project}").toString()
    def agentLabel = (cfg.label ?: 'build').toString()
    def images = (cfg.images instanceof List) ? cfg.images : []
    def source = (cfg.source instanceof Map) ? cfg.source : null
    def composeFile = (cfg.composeFile ?: 'docker/docker-compose.yaml').toString()
    def composeText = (cfg.composeText ?: '').toString()
    if (composeText) {
        composeFile = 'docker-compose.yaml'
    }
    def registryCredential = (cfg.registryCredential ?: 'volcengine-registry').toString()
    def registryHost = (cfg.registryHost ?: 'moyoung-cn-guangzhou.cr.volces.com').toString()
    def timeoutMin = (cfg.timeoutMinutes ?: 60) as int
    def approvalHours = (cfg.approvalHours ?: 24) as int
    def keepBuilds = (cfg.keepBuilds ?: 20).toString()
    def target = "${project}@${host}".toString()

    def refreshed = cdParamsGuard { properties([parameters([
        text(name: 'RELEASE_NOTE', defaultValue: '',
             description: '【必填】本次发布的变更内容、影响范围及风险说明（不得为空或仅空白字符）'),
        booleanParam(name: 'DRY_RUN', defaultValue: false,
             description: '【运维】演练：只检查 SSH 连通和 compose 文件，不构建、不部署、不审批'),
    ])]) }
    if (refreshed) {
        return
    }

    pipeline {
        agent none
        options {
            timestamps()
            disableConcurrentBuilds()
            buildDiscarder(logRotator(numToKeepStr: keepBuilds))
            skipDefaultCheckout()
        }
        stages {
            stage('获取发布版本') {
                agent { label "${agentLabel}" }
                options { timeout(time: 15, unit: 'MINUTES') }
                steps {
                    script {
                        env.STARTER = opsAction.starterName()
                        if (cfg.ops instanceof Map) {
                            // 让侧栏「运维」「配置文件」页面知道目标机（ops-targets.json）
                            opsAction.record([project: project, envs: [prod: [host: host, sshPort: sshPort, sshUser: sshUser,
                                              sshCredential: sshCredential, stackDir: stackDir]]],
                                             [repo: source?.repo ?: '', credentialsId: source?.credentialsId ?: 'github-token',
                                              prodBranch: source?.branch ?: 'main', enableProd: true, ops: cfg.ops])
                        }
                        env.CD_TRACK = 'prod'
                        env.CD_PROD_TARGET = target
                        env.CD_BRANCH = (source?.branch ?: 'official-image').toString()
                        env.CD_STATUS_KIND = project
                        if (source) {
                            checkout([$class: 'GitSCM',
                                      branches: [[name: "*/${source.branch ?: 'main'}"]],
                                      userRemoteConfigs: [[credentialsId: (source.credentialsId ?: 'github-token').toString(), url: source.repo.toString()]]])
                            if (source.submodules == true) {
                                sh 'git submodule update --init --recursive'
                            }
                            env.GIT_FULL = sh(script: 'git rev-parse HEAD', returnStdout: true).trim()
                            env.GIT_SHA = sh(script: 'git rev-parse --short=7 HEAD', returnStdout: true).trim()
                            env.GIT_SUBJECT = sh(script: 'git log -1 --format=%s', returnStdout: true).trim()
                        } else {
                            env.GIT_FULL = ''
                            env.GIT_SHA = ''
                        }
                        if (params['DRY_RUN']?.toString() != 'true') {
                            def requestVersion = (env.GIT_SHA ?: images.collect { it.image ?: '' }.findAll { it }.join(' ')).toString().trim()
                            prodApprovalGate.validateReleaseNote(
                                project: project,
                                target : target,
                                branch : env.CD_BRANCH,
                                version: requestVersion ?: 'official-image',
                            )
                        }
                        cdStatus.update('构建中')
                        // 镜像名先定下来：{sha}-amd64
                        images.each { im ->
                            def img = im.image ? im.image.toString() : "${im.repo}:${env.GIT_SHA}-amd64".toString()
                            env["IMG_${im.var}"] = img
                        }
                        if (composeText) {
                            writeFile file: composeFile, text: composeText
                        }
                        (cfg.files instanceof Map ? cfg.files : [:]).each { name, text ->
                            writeFile file: name.toString(), text: text.toString()
                        }
                        if (params['DRY_RUN']?.toString() == 'true') {
                            env.CD_DRY_RUN = 'true'
                            composeDryRun(cfg + [composeFile: composeFile, stackDir: stackDir])
                        } else {
                            def keep = [composeFile] + ((cfg.extraFiles ?: []).collect { it[0].toString() })
                            stash name: "compose-${env.BUILD_NUMBER}", includes: keep.join(',')
                        }
                    }
                }
            }

            stage('构建验证') {
                when { expression { return env.CD_DRY_RUN != 'true' && images.any { it.repo } } }
                agent { label "${agentLabel}" }
                options { timeout(time: timeoutMin, unit: 'MINUTES') }
                steps {
                    script {
                        for (def im : images) {
                            if (!im.repo) {
                                continue
                            }
                            def image = env["IMG_${im.var}"]
                            def args = []
                            (im.buildArgs instanceof Map ? im.buildArgs : [:]).each { k, v ->
                                args << "--build-arg ${k}=${v.toString().replace('{sha}', env.GIT_FULL ?: '')}".toString()
                            }
                            withEnv(["BUILD_IMAGE=${image}", "BUILD_DOCKERFILE=${im.dockerfile ?: 'Dockerfile'}",
                                     "BUILD_CONTEXT=${im.context ?: '.'}", "BUILD_ARGS=${args.join(' ')}",
                                     "REGISTRY_HOST=${registryHost}"]) {
                                withCredentials([usernamePassword(credentialsId: registryCredential, usernameVariable: 'REGISTRY_USER', passwordVariable: 'REGISTRY_PASSWORD')]) {
                                    sh '''#!/bin/bash
set -euo pipefail
dcfg=$(mktemp -d); trap 'rm -rf "$dcfg"' EXIT
export DOCKER_CONFIG="$dcfg"
printf '%s' "$REGISTRY_PASSWORD" | docker login "$REGISTRY_HOST" --username "$REGISTRY_USER" --password-stdin >/dev/null
if docker manifest inspect "$BUILD_IMAGE" >/dev/null 2>&1; then
  echo "镜像已存在，跳过构建和推送：$BUILD_IMAGE"
else
  docker build $BUILD_ARGS -f "$BUILD_DOCKERFILE" -t "$BUILD_IMAGE" "$BUILD_CONTEXT"
  docker push "$BUILD_IMAGE"
fi
'''
                                }
                            }
                        }
                    }
                }
            }

            stage('发布审批') {
                when { expression { return env.CD_DRY_RUN != 'true' } }
                agent none
                steps {
                    script {
                        cdStatus.update('待审批')
                        def version = (env.GIT_SHA ?: images.collect { it.image ?: '' }.findAll { it }.join(' ')).toString().trim()
                        prodApprovalGate.require(
                            project     : project,
                            target      : target,
                            branch      : env.CD_BRANCH,
                            version     : version ?: 'official-image',
                            image       : images.collect { env["IMG_${it.var}"] }.join(', '),
                            ok          : '批准发布',
                            timeoutHours: approvalHours,
                            timeoutMinutes: cfg.approvalMinutes,
                            extraNotice : (cfg.approvalNotice ?: '').toString(),
                            footer      : (cfg.approvalFooter ?: '失败只回滚镜像，数据和配置不自动回退。').toString(),
                        )
                        cdStatus.update('部署中')
                    }
                }
            }

            stage('部署生产') {
                when { expression { return env.CD_DRY_RUN != 'true' } }
                agent { label "${agentLabel}" }
                options { timeout(time: timeoutMin, unit: 'MINUTES') }
                steps {
                    script {
                        prodApprovalGate.assertApproved(project: project, sha: env.GIT_SHA ?: '', target: target,
                                                        image: images.collect { env["IMG_${it.var}"] }.join(', '))
                        unstash "compose-${env.BUILD_NUMBER}"
                        composeDeploy(cfg + [composeFile: composeFile, stackDir: stackDir, images: images,
                                             registryCredential: registryCredential, registryHost: registryHost])
                        env.CD_PROD_DEPLOYED = 'true'
                        if (env.CD_DRY_RUN != 'true') {
                            cdGitTag(
                                repo              : source?.repo ?: '',
                                credentialsId     : source?.credentialsId ?: 'github-token',
                                label             : agentLabel,
                                project           : project,
                                dingtalkCredential: (cfg.dingtalkCredential ?: 'dingtalk-webhook').toString(),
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
                        currentBuild.description = '演练完成'
                    } else if (env.CD_PROD_DEPLOYED == 'true') {
                        cdStatus.finish('success')
                        prodApprovalGate.recordResult('SUCCESS', [project: project, target: target, image: images.collect { env["IMG_${it.var}"] }.join(', ')])
                    }
                }
            }
            unstable {
                script {
                    if (env.CD_DRY_RUN != 'true' && env.CD_PROD_DEPLOYED == 'true' && env.CD_RESULT_RECORDED != 'true') {
                        cdStatus.finish('unstable')
                        prodApprovalGate.recordResult('UNSTABLE', [project: project, target: target, image: images.collect { env["IMG_${it.var}"] }.join(', ')])
                    }
                }
            }
            failure {
                script {
                    cdStatus.finish('failure')
                    prodApprovalGate.recordResult('FAILURE', [project: project, target: target, image: images.collect { env["IMG_${it.var}"] }.join(', ')])
                }
            }
            aborted {
                script {
                    cdStatus.finish('aborted')
                    prodApprovalGate.recordResult('ABORTED', [project: project, target: target, image: images.collect { env["IMG_${it.var}"] }.join(', ')])
                }
            }
        }
    }
}
