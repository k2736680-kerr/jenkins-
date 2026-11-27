@Library('jenkins-library@go-image') _

// martechmng-be：一个 Job，两类入口
// 1) ACTION=流水线（默认，含 webhook）→ goCdPipeline 三步 CD
// 2) ACTION=服务重启 / 健康检查 / 配置发布 → 只调 jenkins-ops，绝不进 CD
// 已移除：部署、日志查询（日志用侧栏「实时日志」）

def publishOpsPage(String configExportPath = null) {
    writeFile(file: 'ops-title.txt', text: (env.OPS_ACTION ?: 'ops') + '\n', encoding: 'UTF-8')
    def arts = 'ops-output.txt,ops-title.txt,ops-config-diff.txt'
    // 配置发布：产物按环境命名（config-test.yaml / config-prod.yaml），不是 git master
    if (configExportPath) {
        arts += ",${configExportPath}"
    }
    archiveArtifacts artifacts: arts, fingerprint: false, allowEmptyArchive: true
}

def releaserSubmitters() {
    def all = (env.TEST_RELEASERS?.toString()?.trim() ?: 'admin').split(',').collect { it.trim() }.findAll { it }
    if (!all.contains('admin')) {
        all = ['admin'] + all
    }
    // 防自批用账号 id，不用显示名
    def starter = env.STARTER_ID?.toString()?.trim() ?: env.STARTER?.toString()?.trim()
    if (!starter || starter == 'admin') {
        def list = all.unique()
        list.remove('admin')
        list.add(0, 'admin')
        return [submitter: list.join(',')]
    }
    def others = all.findAll { it != starter }.unique()
    if (!others) {
        others = ['admin']
    }
    others.remove('admin')
    others.add(0, 'admin')
    return [submitter: others.join(',')]
}

def sendOpsCard(Map opts) {
    def card = [:]
    card.putAll(opts ?: [:])
    card.credentialId = 'dingtalk-webhook'
    card.project = 'martechmng-be'
    dingCard(card)
}

@NonCPS
def upsertConfigSecretFile(String credId, byte[] data) {
    // 走 ClassFilter 白名单插件，避免 Pipeline 沙箱拦 FileCredentialsImpl
    return martech.ops.ConfigSecrets.upsert(
        credId,
        "martechmng-be config master (${credId})",
        'config.yaml',
        data
    )
}

def action = params.ACTION?.toString()?.trim()
if (!action) {
    action = '流水线'
}

if (action in ['部署', '日志查询']) {
    error("动作「${action}」已下线。部署请用「流水线」走 CD 测发；查日志请用任务侧栏「实时日志」。")
}
// 兼容旧书签：导出配置/配置发布 → 统一成「配置」
if (action in ['导出配置', '配置发布']) {
    action = '配置'
}
if (!(action in ['流水线', '服务重启', '健康检查', '配置'])) {
    error('只允许选择：流水线、服务重启、健康检查、配置')
}

env.OPS_ACTION = action

// GitHub push 触发时默认参数 BRANCH=test，必须按最近 PushEvent 解析真实分支
def cdBranch = (params.BRANCH ?: 'test').toString().trim()
def ghPushCauses = currentBuild.getBuildCauses('com.cloudbees.jenkins.GitHubPushCause')
if (action == '流水线' && ghPushCauses && !ghPushCauses.isEmpty()) {
    def pushed = null
    node('test-host') {
        withCredentials([usernamePassword(credentialsId: 'github-token', usernameVariable: 'GH_USER', passwordVariable: 'GH_TOKEN')]) {
            sh '''#!/bin/bash
set -euo pipefail
curl -fsS \
  -H "Authorization: Bearer ${GH_TOKEN}" \
  -H "Accept: application/vnd.github+json" \
  -H "X-GitHub-Api-Version: 2022-11-28" \
  "https://api.github.com/repos/Ad-Quanta/martechmng-be/events?per_page=30" \
  > gh-events.json
'''
            pushed = sh(
                script: '''#!/bin/bash
set -euo pipefail
python3 - <<'PY'
import json
events = json.load(open("gh-events.json", encoding="utf-8"))
for e in events:
    if e.get("type") != "PushEvent":
        continue
    ref = ((e.get("payload") or {}).get("ref") or "")
    if ref.startswith("refs/heads/"):
        print(ref[len("refs/heads/"):], end="")
        break
PY
''',
                returnStdout: true
            ).trim()
        }
    }
    if (!pushed) {
        echo 'GitHub push 未解析到分支，跳过（避免误用默认 test）'
        currentBuild.result = 'SUCCESS'
        currentBuild.description = 'webhook｜未解析到 PushEvent 分支｜已跳过'
        return
    }
    if (!(pushed in ['test', 'master'])) {
        echo "忽略非约定分支 push: ${pushed}"
        currentBuild.result = 'SUCCESS'
        currentBuild.description = "webhook｜忽略分支 ${pushed}"
        return
    }
    cdBranch = pushed
    echo "GitHub push → BRANCH=${cdBranch}"
    currentBuild.description = "webhook｜${cdBranch}｜${ghPushCauses[0].shortDescription ?: 'GitHub push'}"
}

// —— 运维：纯 scripted，不声明 pipeline{}，避免与 goCdPipeline 冲突 ——
if (action in ['服务重启', '健康检查', '配置']) {
    def starterId = env.STARTER_ID?.toString()?.trim() ?: env.STARTER?.toString()?.trim()
    def starterName = env.STARTER?.toString()?.trim() ?: starterId
    try {
    timestamps {
        def canRelease = env.CAN_TEST_RELEASE?.toString() == 'true'
        if (action in ['服务重启', '配置'] && !canRelease) {
            error('没有测试环境运维权限（需要 TestRelease）')
        }
        echo "运维动作=${action} starter=${starterName ?: '（无）'} starterId=${starterId ?: '（无）'} canRelease=${canRelease}（不进入代码 CD）"
        currentBuild.displayName = "#${env.BUILD_NUMBER} ${action}"
        currentBuild.description = "运维｜${action}｜发起 ${starterName ?: '未知'}"

        if (action == '服务重启') {
            def gate = releaserSubmitters()
            sendOpsCard(
                result  : 'wait',
                envName : '测试服',
                headline: '请确认是否重启测试服',
                who     : starterName ?: '未知',
                whoLabel: '发起人',
                rows    : [
                    ['动作', '只重启服务，不发布代码'],
                    ['机器', '10.0.30.155'],
                ],
            )
            def approver = timeout(time: 8, unit: 'HOURS') {
                input message: "确认重启测试环境 martechmng-be（10.0.30.155）？\n发起人：${starterName ?: '（无）'}\n本动作只重启服务，不跑代码流水线。",
                      ok: '重启',
                      submitter: gate.submitter,
                      submitterParameter: 'APPROVER'
            }
            if (starterId && starterId != 'admin' && approver == starterId) {
                error('当前账号不能审批此构建')
            }
            def approverName = clickName(approver?.toString()) ?: '未知'
            def approvedAt = new Date().format('yyyy-MM-dd HH:mm', TimeZone.getTimeZone('Asia/Shanghai'))
            currentBuild.displayName = "#${env.BUILD_NUMBER} ${approverName} ${approvedAt} 重启"
            currentBuild.description = "运维重启｜发起 ${starterName ?: '未知'} / 批准 ${approverName}"
            node('test-host') {
                sh '''
                    set -euo pipefail
                    ssh -i /home/jenkins/agent/ops-key \
                      -o IdentitiesOnly=yes \
                      -o StrictHostKeyChecking=yes \
                      -o UserKnownHostsFile=/home/jenkins/agent/ops-known_hosts \
                      jenkins-ops@10.0.30.155 restart > ops-output.txt
                    echo "OPS_OK restart" >> ops-output.txt
                '''
                publishOpsPage()
            }
            try {
                sendOpsCard(
                    result  : 'success',
                    envName : '测试服',
                    headline: '测试服已重启',
                    who     : approverName,
                    whoLabel: '操作人',
                    rows    : [
                        ['发起人', starterName ?: '未知'],
                        ['动作', '只重启服务，不发布代码'],
                    ],
                )
            } catch (Throwable e) {
                echo "dingtalk notify failed: ${e}"
            }
        } else if (action == '健康检查') {
            node('test-host') {
                sh '''
                    set -euo pipefail
                    ssh -i /home/jenkins/agent/ops-key \
                      -o IdentitiesOnly=yes \
                      -o StrictHostKeyChecking=yes \
                      -o UserKnownHostsFile=/home/jenkins/agent/ops-known_hosts \
                      jenkins-ops@10.0.30.155 health > ops-output.txt
                    echo "OPS_OK health" >> ops-output.txt
                '''
                publishOpsPage()
            }
        } else if (action == '配置') {
            // 一个入口：下面选环境 + 导出配置 / 上传发布
            def target = (params.CONFIG_TARGET ?: 'test').toString().trim().toLowerCase()
            if (!(target in ['test', 'prod'])) {
                error('环境只允许 test 或 prod')
            }
            def op = (params.CONFIG_OP ?: '导出配置').toString().trim()
            if (op in ['export', '导出', '下载', '查看']) {
                op = '导出配置'
            } else if (op in ['upload', '上传', '上传文件', '发布', '配置发布']) {
                op = '上传发布'
            }
            if (!(op in ['导出配置', '上传发布'])) {
                error('请选择：导出配置 或 上传发布')
            }
            def credId = (target == 'prod') ? 'martechmng-be-config-prod' : 'martechmng-be-config-test'

            if (op == '导出配置') {
                currentBuild.displayName = "#${env.BUILD_NUMBER} 配置·导出 ${target}"
                currentBuild.description = "配置｜导出｜${target}｜只下载｜发起 ${starterName ?: '未知'}"
                node('test-host') {
                    sh '''
                        set -euo pipefail
                        rm -rf cfg-export
                        mkdir -p cfg-export
                        rm -f ops-output.txt ops-title.txt ops-config-diff.txt
                    '''
                    withCredentials([file(credentialsId: credId, variable: 'CONFIG_SECRET_FILE')]) {
                        sh 'cp "$CONFIG_SECRET_FILE" incoming-config.yaml'
                    }
                    def exportRel = "cfg-export/config-${target}.yaml"
                    def text = readFile(file: 'incoming-config.yaml', encoding: 'UTF-8')
                    writeFile(file: exportRel, text: text, encoding: 'UTF-8')
                    writeFile(file: 'ops-output.txt', text: "EXPORT_OK target=${target} artifact=${exportRel}\n只下载，未写入服务器，未重启。\n", encoding: 'UTF-8')
                    env.CFG_EXPORT_PATH = exportRel
                    publishOpsPage(env.CFG_EXPORT_PATH)
                }
            } else {
                def note = (params.CHANGE_NOTE ?: '').toString().trim().replace('\r', ' ').replace('\n', ' ')
                if (!note) {
                    error('上传发布必须填写变更说明')
                }
                if (note.length() > 500) {
                    error('CHANGE_NOTE 过长（最多 500 字）')
                }
                def configText = (params.CONFIG_YAML ?: '').toString()
                if (configText != null) {
                    configText = configText.replace('\r\n', '\n').replace('\r', '\n')
                }
                if (!configText || !configText.trim()) {
                    error('请选择本地配置文件或粘贴到 CONFIG_YAML')
                }

                currentBuild.displayName = "#${env.BUILD_NUMBER} 配置·上传 ${target}"
                currentBuild.description = "配置｜上传发布｜${target}｜发起 ${starterName ?: '未知'}｜${note}"
                def publisher = starterName ?: '未知'
                def envLabel = target == 'prod' ? '正式环境' : '测试环境'

                if (target == 'prod') {
                    def allowed = (env.PROD_RELEASERS ?: '').toString().trim()
                    if (!allowed) {
                        error('没有可批准正式配置的账号。请在任务权限里单独授予「正式环境发布」。')
                    }
                    def approver = timeout(time: 8, unit: 'HOURS') {
                        input message: "确认将配置写入【正式环境】并重启？\n发起人：${starterName ?: '（无）'}\n说明：${note}\n只有正式环境发布权限的人可点。点下去会记下这个人的名字。",
                              ok: '发布正式配置',
                              submitter: allowed,
                              submitterParameter: 'APPROVER'
                    }
                    publisher = clickName(approver?.toString()) ?: '未知'
                    currentBuild.description = "配置｜上传发布｜prod｜批准 ${publisher}｜${note}"
                }

                node('test-host') {
                    sh '''
                        set -euo pipefail
                        rm -f incoming-config.yaml ops-output.txt ops-config-diff.txt config.b64
                        rm -rf cfg-export
                        mkdir -p cfg-export
                    '''
                    writeFile(file: 'incoming-config.yaml', text: configText, encoding: 'UTF-8')
                    def exportRel = "cfg-export/config-${target}.yaml"
                    writeFile(file: exportRel, text: configText, encoding: 'UTF-8')
                    env.CFG_EXPORT_PATH = exportRel
                    sh 'base64 -w0 incoming-config.yaml > config.b64'
                    withEnv([
                        "CFG_TARGET=${target}",
                        "CFG_NOTE=${note}",
                        "CFG_OPERATOR=${starterName ?: 'unknown'}",
                    ]) {
                        sh '''
                            set +x
                            set -euo pipefail
                            B64=$(cat config.b64)
                            {
                              echo "TARGET=${CFG_TARGET}"
                              echo "DRY_RUN=false"
                              printf 'CHANGE_NOTE=%s\n' "${CFG_NOTE}"
                              echo "OPERATOR=${CFG_OPERATOR}"
                              echo "BUILD_URL=${BUILD_URL:-}"
                              echo "CONFIG_B64=${B64}"
                            } | ssh -i /home/jenkins/agent/ops-key \
                                  -o IdentitiesOnly=yes \
                                  -o StrictHostKeyChecking=yes \
                                  -o UserKnownHostsFile=/home/jenkins/agent/ops-known_hosts \
                                  jenkins-ops@10.0.30.155 config-deploy | tee ops-output.txt
                            awk 'BEGIN{p=0} /^===== redacted diff/{p=1} p{print} /^CONFIG_DEPLOY_OK/{exit}' ops-output.txt > ops-config-diff.txt || true
                            grep -q 'CONFIG_DEPLOY_OK' ops-output.txt
                            echo "OPS_OK config-deploy" >> ops-output.txt
                        '''
                    }
                    publishOpsPage(env.CFG_EXPORT_PATH)
                }

                try {
                    def msg = upsertConfigSecretFile(credId, configText.getBytes('UTF-8'))
                    echo msg
                } catch (Throwable e) {
                    // 服务器已写入成功；母本回写失败不把整次发布打成 FAILURE
                    echo "WARN: 回写 Secret file 母本失败（配置已在服务器生效）: ${e}"
                    currentBuild.description = "${currentBuild.description ?: ''}｜母本回写失败需审批脚本签名"
                }

                try {
                    sendOpsCard(
                        result  : 'success',
                        envName : envLabel,
                        headline: "${envLabel}配置已写入并重启",
                        who     : publisher,
                        whoLabel: '发布人',
                        rows    : [
                            ['发起人', starterName ?: '未知'],
                            ['说明', note],
                        ],
                    )
                } catch (Throwable e) {
                    echo "dingtalk notify failed: ${e}"
                }
            }
        }
        echo "OPS SUCCESS action=${env.OPS_ACTION}"
    }
    } catch (Throwable opsErr) {
        def reason = (opsErr?.message ?: '执行失败').toString().take(180)
        try {
            sendOpsCard(
                result  : 'fail',
                envName : action,
                headline: "${action}失败",
                who     : starterName ?: '未知',
                whoLabel: '发起人',
                reason  : reason,
                tip     : '打开构建日志查看完整输出。',
            )
        } catch (Throwable ignored) {
            echo "dingtalk notify failed: ${ignored}"
        }
        throw opsErr
    }
    return
}

// —— 代码 CD（唯一进入 goCdPipeline 的路径）——
// 对齐 vega-api go-image：worker 打包，目标机只 pull。
// 试跑期：projectName/stackDir/publishPort 用 trial，避免动 8082 现网；切流后再改回。
goCdPipeline(
    projectName       : 'martechmng-be-trial',
    repo              : 'https://github.com/Ad-Quanta/martechmng-be.git',
    credentialsId     : 'github-token',
    branch            : cdBranch,
    testBranch        : 'test',
    prodBranch        : 'master',
    // CI 需要 git/make；用已有 go-build:1.26-r2（go1.26.11，满足 go 1.26.10）
    image             : 'moyoung-cn-guangzhou.cr.volces.com/service/go-build:1.26-r2',
    testCmd           : 'make test-ci',
    checkMigrations   : false,
    dingtalkCredential: 'dingtalk-webhook',
    registryCredential: 'volcengine-registry',
    env               : [
        GOPROXY              : 'https://goproxy.cn,direct',
        SERVICES_COVER_MIN   : '90',
        HANDLERS_COVER_MIN   : '90',
        MIDDLEWARE_COVER_MIN : '90',
    ],

    imageRepo         : 'moyoung-cn-guangzhou.cr.volces.com/ad_products/martechmng-be',
    build             : [
        dockerfile   : 'Dockerfile',
        goBuildImage : 'moyoung-cn-guangzhou.cr.volces.com/service/golang:1.26.10-alpine',
        runtimeImage : 'moyoung-cn-guangzhou.cr.volces.com/service/go-runtime:alpine3.20-r4-{arch}',
    ],

    test              : [
        target       : 'test-155-trial',
        host         : '10.0.30.155',
        sshUser      : 'hadoop',
        sshCredential: 'martech-test-ssh',
        publishPort  : '19082',
        platform     : 'linux/amd64',
        stackDir     : '/data/stacks/martechmng-be-trial',
        envFile      : '/data/stacks/martechmng-be-trial/otel.env',
        mounts       : [
            [src: '/home/hadoop/Projects/martechmng-be/config.yaml',       dst: '/app/config.yaml',       mode: 'ro'],
            [src: '/home/hadoop/Projects/martechmng-be/pkg/storage/admob', dst: '/app/pkg/storage/admob', mode: 'rw'],
        ],
    ],
    prod              : [
        target       : 'prod-tencent',
        host         : '100.105.26.78',
        sshPort      : '8722',
        sshCredential: 'prod-ssh',
        publishPort  : '8082',
        platform     : 'linux/amd64',
        imageRepo    : 'moyoung-ap-southeast-1.cr.volces.com/ad_products/martechmng-be',
        envFile      : '/data/stacks/martechmng-be/otel.env',
        mounts       : [
            [src: '/data/stacks/martechmng-be/config.yaml', dst: '/app/config.yaml',       mode: 'ro'],
            [src: '/data/stacks/martechmng-be/admob',       dst: '/app/pkg/storage/admob', mode: 'rw'],
        ],
        deploy       : [
            services: [[
                name     : 'app',
                container: 'martechmng-be',
                ports    : [],
                compose  : [network_mode: 'host', stop_grace_period: '60s'],
                health   : [type: 'http', port: '8082', path: '/', ok: [200, 401, 404]],
            ]],
        ],
    ],

    deploy            : [
        containerPort : '8080',
        composeFile   : 'deploy/docker-compose.yaml',
        healthWaitSec : 180,
        extraHosts    : ['host.docker.internal:host-gateway'],
        logging       : [driver: 'json-file', options: ['max-size': '100m', 'max-file': '7']],
        services      : [[
            name     : 'app',
            container: 'martechmng-be-trial',
            health   : [type: 'http', path: '/', ok: [200, 401, 404]],
        ]],
    ],

    // go-build 镜像内无 swag；必须先 install（2026-11-25 #152）
    // 暂不写 apifoxProject：goApiDocs 在 apifoxBranch 为空时 withEnv 不导出变量，
    // set -u 会报 APIFOX_BRANCH: parameter not set（#157）。生成 docs 仍执行。
    apiDocs           : [
        cmd           : 'go install github.com/swaggo/swag/cmd/swag@v1.16.6 && swag init -g cmd/server/main.go -o docs/api --parseDependency --parseInternal',
        pushBranch    : 'test',
        commitMessage : 'chore: update swagger docs',
    ],
)

