// 固定动作：查看日志 / 健康检查 / 重启（测试服、正式服）。Go / PHP / Next.js 共用。
// 2026-12-02 起日常入口是任务侧栏「运维」页面（插件 martech-ops-report 1.36），构建参数里不再放 ACTION。
// 这里保留：record() 给「运维」「配置文件」页面写目标机；run() 只在任务自己加了 ACTION 参数时才会走到。
// 由 goCdPipeline / phpCdPipeline / nextjsCdPipeline 在进入发布流程前调用：
//   if (opsAction.handles()) { opsAction.run(img, cfg); return }
// 参数 ACTION / LINES 由 opsParams 提供（goParams / phpParams / nextjsParams 已自动带上）。
//
// 权限：
//   能点「构建」的人（项目用户）可以做所有测试服动作和正式服的查看日志、健康检查。
//   正式服·重启 要项目管理员（ProdRelease 角色）或 admin 再点一次确认。
// 只通过发布用的 SSH 账号操作 STACK_DIR 里的这个 compose 项目，不碰别的容器。

def handles() {
    // 只认 opsParams 里的固定动作；别的值（如 martech 旧的「流水线」）照常走发布流程
    def a = (params['ACTION'] ?: '').toString().trim()
    return a != opsParams.releaseName() && opsParams.actions().contains(a)
}

def run(Map img, Map cfg = [:]) {
    def action = (params['ACTION'] ?: '').toString().trim()
    def parts = action.split('·')
    if (parts.length != 2) {
        error("不认识的动作：${action}")
    }
    def envName = [测试服: 'test', 正式服: 'prod'][parts[0]]
    def op = [查看日志: 'logs', 健康检查: 'health', 重启: 'restart'][parts[1]]
    if (!envName || !op) {
        error("不认识的动作：${action}")
    }
    def enableProd = (cfg.enableProd == true || cfg.enableProd?.toString() == 'true')
    if (envName == 'prod' && cfg.containsKey('enableProd') && !enableProd) {
        error('这个项目还没开正式服（enableProd=false）')
    }
    def e = img.envs[envName]
    if (!e?.host || !e?.sshCredential) {
        error("${parts[0]} 没有配置 host / sshCredential")
    }
    def lines = (params['LINES'] ?: '200').toString().trim()
    // 应用日志目录：任务里 ops: [appLogDir: '...'] 可改；PHP 默认 Laravel 的 storage/logs；写 '' 关掉
    def appLogDir = (cfg.ops instanceof Map && cfg.ops.containsKey('appLogDir'))
        ? (cfg.ops.appLogDir ?: '').toString()
        : '/var/www/html/storage/logs'
    def label = (cfg.deployLabel ?: cfg.label ?: 'build').toString()
    def starter = starterName()

    currentBuild.displayName = "#${env.BUILD_NUMBER} ${action}"
    currentBuild.description = "${action}｜发起 ${starter}"

    if (envName == 'prod' && op == 'restart') {
        def allowed = prodApprovers()
        def approver = timeout(time: 8, unit: 'HOURS') {
            input message: "确认重启正式服 ${img.project}（${e.host}）？\n发起人：${starter}\n只重启容器，不发布代码。",
                  ok: '重启正式服',
                  submitter: allowed,
                  submitterParameter: 'OPS_APPROVER'
        }
        currentBuild.description = "${action}｜发起 ${starter}｜确认 ${approver ?: '未知'}"
    }

    node(label) {
        timestamps {
            writeFile file: '.ops.sh', text: libraryResource('ops.sh')
            withCredentials([sshUserPrivateKey(credentialsId: e.sshCredential, keyFileVariable: 'SSH_KEY')]) {
                withEnv([
                    "OPS_HOST=${e.host}", "OPS_PORT=${e.sshPort ?: '22'}", "OPS_USER=${e.sshUser ?: 'deploy'}",
                    "OPS_OP=${op}", "OPS_PROJECT=${img.project}", "OPS_STACK=${e.stackDir}", "OPS_LINES=${lines}", "OPS_APP_LOG_DIR=${appLogDir}",
                ]) {
                    sh '''#!/bin/bash
                        set -euo pipefail
                        echo "目标 ${OPS_USER}@${OPS_HOST}  项目 ${OPS_PROJECT}  动作 ${OPS_OP}"
                        ssh -i "$SSH_KEY" -p "$OPS_PORT" -o StrictHostKeyChecking=accept-new -o IdentitiesOnly=yes \
                            -o BatchMode=yes -o ConnectTimeout=20 "${OPS_USER}@${OPS_HOST}" \
                            "bash -s -- '${OPS_OP}' '${OPS_PROJECT}' '${OPS_STACK}' '${OPS_LINES}' '${OPS_APP_LOG_DIR}'" < .ops.sh
                    '''
                }
            }
            sh 'rm -f .ops.sh'
        }
    }
}

/**
 * 把目标机信息写到任务目录 ops-targets.json，给任务侧栏「配置文件」页面用（插件 martech-ops-report）。
 * 只有主机、端口、账号、凭据 ID、目录和文件名，不含密码。
 * 任务里 ops: [configFile: 'config.yaml'] 改文件名（默认 .env，在 STACK_DIR 下）；
 * 配置不在 STACK_DIR 时写 ops: [configPaths: [test: '/绝对路径', prod: '/绝对路径']]。
 */
@NonCPS
def record(Map img, Map cfg = [:]) {
    try {
        def job = currentBuild.rawBuild.parent
        def enableProd = !cfg.containsKey('enableProd') || cfg.enableProd == true || cfg.enableProd?.toString() == 'true'
        def file = (cfg.ops instanceof Map && cfg.ops.configFile) ? cfg.ops.configFile.toString() : '.env'
        def envs = [:]
        ['test', 'prod'].each { n ->
            def e = img.envs[n]
            if (e?.host && e?.sshCredential && (n != 'prod' || enableProd)) {
                envs[n] = [host: e.host.toString(), port: (e.sshPort ?: '22').toString(), user: (e.sshUser ?: 'deploy').toString(),
                           credential: e.sshCredential.toString(), stackDir: e.stackDir.toString()]
                def paths = (cfg.ops instanceof Map && cfg.ops.configPaths instanceof Map) ? cfg.ops.configPaths : [:]
                if (paths[n]) {
                    envs[n].configPath = paths[n].toString()
                }
            }
        }
        def appLogDir = (cfg.ops instanceof Map && cfg.ops.containsKey('appLogDir'))
            ? (cfg.ops.appLogDir ?: '').toString()
            : '/var/www/html/storage/logs'
        def testBranch = (cfg.testBranch ?: 'test').toString()
        def prodBranch = (cfg.prodBranch ?: 'main').toString()
        def publish = [
            repo         : (cfg.repo ?: '').toString(),
            credentialsId: (cfg.credentialsId ?: '').toString(),
            testBranch   : testBranch,
            prodBranch   : prodBranch,
            enableProd   : enableProd,
        ]
        def text = groovy.json.JsonOutput.prettyPrint(groovy.json.JsonOutput.toJson(
            [project: img.project.toString(), configFile: file, appLogDir: appLogDir, envs: envs, publish: publish]))
        def f = new File(job.rootDir, 'ops-targets.json')
        if (!f.exists() || f.text != text) {
            f.text = text
        }
    } catch (Throwable ignored) {
    }
}

/** 正式服确认名单：admin + 任务 PROD_RELEASERS + 有 ProdRelease 角色且范围含本任务的人。 */
def prodApprovers() {
    def ids = ['admin']
    def text = (env.PROD_RELEASERS ?: '').toString()
    ids += text.split(',').collect { it.trim() }.findAll { it && it != 'null' }
    ids += prodRoleUsers()
    return ids.unique().join(',')
}

@NonCPS
def prodRoleUsers() {
    def out = []
    try {
        def m = jenkins.model.Jenkins.get().authorizationStrategy
            .getRoleMap(com.synopsys.arc.jenkins.plugins.rolestrategy.RoleType.Project)
        def job = (env.JOB_NAME ?: '').toString()
        m.getRoles().each { r ->
            if (r.permissions.any { it.id == 'hudson.model.Item.ProdRelease' } && r.pattern.matcher(job).matches()) {
                m.getSidsForRole(r.name).each { sid ->
                    def v = sid?.toString()
                    if (v && v != 'authenticated' && v != 'anonymous') {
                        out << v
                    }
                }
            }
        }
    } catch (Throwable ignored) {
    }
    return out
}

@NonCPS
def starterName() {
    try {
        def c = currentBuild.rawBuild.getCause(hudson.model.Cause.UserIdCause)
        if (c) {
            return c.userName ?: c.userId
        }
    } catch (Throwable ignored) {
    }
    return '自动触发'
}
