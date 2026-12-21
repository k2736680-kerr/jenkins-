// 正式环境（Production）统一发布审批与审计门禁。
//
// 所有项目（Go / PHP / Next.js / Python / Flutter / 独立流水线）共用本文件作为单一真相源：
//   1. validateReleaseNote(cfg)：验证/构建/部署测试服前校验正式发布必填「发布说明」（非空非纯空白）
//      并记录申请人（UserIdCause）与申请时间；测试服流程完全不受影响。
//   2. approvers()：全局 Administer 角色全部成员（含 admin / Mario / Frank 等）
//      ∪ 当前任务匹配到的 ProdRelease 角色成员（项目管理员）∪ env.PROD_RELEASERS。
//      按公司现有规则，不排除申请人本人。
//   3. require(cfg)：审批弹窗展示项目、目标环境、发布版本、申请人、申请时间、发布说明；
//      拒绝/取消/超时记录审计并中止，不得执行部署。
//   4. assertApproved(cfg)：部署正式服前二次断言：
//      禁止 Restart from Stage 直接从部署正式服重启跳过审批；
//      必须存在 CD_PROD_APPROVED='true'、审批人 ID 与有效发布说明。
//   5. recordResult(result, cfg)：记录发布结果到控制台、控制器持久 JSONL（prod-release-audit.jsonl）
//      及（如在节点工作区内）归档产物 prod-release-audit.json。

def call(Map cfg = [:]) {
    return require(cfg)
}

/** 去除常规空白及全角空格后是否还有实质内容。 */
@NonCPS
def isValidNote(Object raw) {
    def s = (raw == null) ? '' : raw.toString()
    if (!s || s == 'null') {
        return false
    }
    return s.replaceAll(/[\s\u3000]+/, '').length() > 0
}

@NonCPS
def normalizeNote(Object raw) {
    if (raw == null) {
        return ''
    }
    def s = raw.toString()
    return (s == 'null') ? '' : s.trim()
}

@NonCPS
def nowCn() {
    return new Date().format('yyyy-MM-dd HH:mm:ss', TimeZone.getTimeZone('Asia/Shanghai'))
}

/** 提取构建发起人信息（优先 UserIdCause）。 */
@NonCPS
def requesterInfo() {
    try {
        def c = currentBuild.rawBuild.getCause(hudson.model.Cause.UserIdCause)
        if (c) {
            def id = (c.userId ?: '').toString().trim()
            def name = (c.userName ?: '').toString().trim()
            if (!name && id) {
                def u = hudson.model.User.getById(id, false)
                name = (u?.getDisplayName() ?: u?.fullName ?: '').toString().trim()
            }
            return [id: id, name: name ?: id ?: '未知', isUser: true]
        }
    } catch (Throwable ignored) {
    }
    try {
        def all = currentBuild.rawBuild.getCauses()
        def desc = (all && !all.isEmpty()) ? (all[0].shortDescription ?: '非人工触发').toString().trim() : '未知'
        return [id: '', name: desc, isUser: false]
    } catch (Throwable ignored) {
    }
    return [id: '', name: '未知', isUser: false]
}

/**
 * 正式发布申请前置校验（在验证 / 构建 / 部署测试服之前调用）。
 * 仅在正式发布轨道校验；测试服完全跳过。
 */
def validateReleaseNote(Map cfg = [:]) {
    def req = requesterInfo()
    env.CD_REQUESTER_ID = req.id ?: ''
    env.CD_REQUESTER_NAME = req.name ?: (env.STARTER ?: '未知')
    if (!env.CD_REQUESTED_AT) {
        env.CD_REQUESTED_AT = nowCn()
    }

    def raw = cfg.containsKey('releaseNote') ? cfg.releaseNote : params['RELEASE_NOTE']
    def note = normalizeNote(raw)
    if (!isValidNote(note)) {
        env.CD_PROD_APPROVAL_STATUS = 'BLOCKED_NO_RELEASE_NOTE'
        appendAuditRecord([
            event         : 'BLOCKED_NO_RELEASE_NOTE',
            approvalStatus: 'BLOCKED',
            deployResult  : 'NOT_DEPLOYED',
            reason        : '正式环境发布说明为空或仅包含空白字符',
            project       : (cfg.project ?: env.JOB_BASE_NAME ?: env.JOB_NAME ?: '').toString(),
            target        : (cfg.target ?: env.CD_PROD_TARGET ?: 'prod').toString(),
            branch        : (cfg.branch ?: env.CD_BRANCH ?: '').toString(),
            version       : (cfg.version ?: env.GIT_SHA ?: '').toString(),
            releaseNote   : '',
        ])
        error('正式环境发布必须填写有效的「发布说明」（不得为空或仅包含空白字符），请注明功能变更、修复内容、影响范围及必要风险后重新提交。')
    }

    env.CD_RELEASE_NOTE = note
    env.CD_PROD_APPROVAL_STATUS = 'PENDING'
    env.CD_PROD_APPROVED = 'false'
    appendAuditRecord([
        event         : 'REQUESTED',
        approvalStatus: 'PENDING',
        deployResult  : '',
        project       : (cfg.project ?: env.JOB_BASE_NAME ?: env.JOB_NAME ?: '').toString(),
        target        : (cfg.target ?: env.CD_PROD_TARGET ?: 'prod').toString(),
        branch        : (cfg.branch ?: env.CD_BRANCH ?: '').toString(),
        version       : (cfg.version ?: env.GIT_SHA ?: '').toString(),
        releaseNote   : note,
    ])
    return note
}

/** 正式环境可审批名单：全部全局 Administer 用户 + 项目 ProdRelease 角色成员 + PROD_RELEASERS。 */
def approvers() {
    def ids = ['admin']
    def text = (env.PROD_RELEASERS ?: '').toString()
    ids += text.split(',').collect { it?.trim() }.findAll { it && it != 'null' }
    ids += globalAdminUsers()
    ids += prodRoleUsers()
    return ids.collect { it?.toString()?.trim() }.findAll { it && it != 'null' }.unique().join(',')
}

@NonCPS
def sidText(Object sid) {
    if (sid == null) {
        return ''
    }
    try {
        if (sid.metaClass.respondsTo(sid, 'getSid')) {
            return (sid.getSid() ?: '').toString().trim()
        }
    } catch (Throwable ignored) {
    }
    return sid.toString().trim()
}

@NonCPS
def globalAdminUsers() {
    def out = []
    try {
        def s = jenkins.model.Jenkins.get().authorizationStrategy
        if (s != null && s.metaClass.respondsTo(s, 'getRoleMap', com.synopsys.arc.jenkins.plugins.rolestrategy.RoleType)) {
            def m = s.getRoleMap(com.synopsys.arc.jenkins.plugins.rolestrategy.RoleType.Global)
            if (m != null) {
                m.getRoles().each { r ->
                    if (r.permissions.any { it.id == 'hudson.model.Jenkins.Administer' }) {
                        m.getSidsForRole(r.name).each { sid ->
                            def v = sidText(sid)
                            if (v && v != 'authenticated' && v != 'anonymous') {
                                out << v
                            }
                        }
                    }
                }
            }
        }
    } catch (Throwable ignored) {
    }
    return out
}

@NonCPS
def prodRoleUsers() {
    def out = []
    try {
        def s = jenkins.model.Jenkins.get().authorizationStrategy
        if (s != null && s.metaClass.respondsTo(s, 'getRoleMap', com.synopsys.arc.jenkins.plugins.rolestrategy.RoleType)) {
            def m = s.getRoleMap(com.synopsys.arc.jenkins.plugins.rolestrategy.RoleType.Project)
            def job = (env.JOB_NAME ?: '').toString()
            if (m != null) {
                m.getRoles().each { r ->
                    if (r.permissions.any { it.id == 'hudson.model.Item.ProdRelease' } && r.pattern.matcher(job).matches()) {
                        m.getSidsForRole(r.name).each { sid ->
                            def v = sidText(sid)
                            if (v && v != 'authenticated' && v != 'anonymous') {
                                out << v
                            }
                        }
                    }
                }
            }
        }
    } catch (Throwable ignored) {
    }
    return out
}

/** 正式环境管理员审批门禁（带信息展示、防空说明、拒绝/超时审计）。 */
def require(Map cfg = [:]) {
    def project = (cfg.project ?: env.JOB_BASE_NAME ?: env.JOB_NAME ?: 'app').toString()
    def target = (cfg.target ?: env.CD_PROD_TARGET ?: 'prod').toString()
    def branch = (cfg.branch ?: env.CD_BRANCH ?: '').toString()
    def version = (cfg.version ?: env.GIT_SHA ?: '').toString()
    def image = (cfg.image ?: env.CD_PROD_IMAGE ?: '').toString()
    def okText = (cfg.ok ?: '发布正式服').toString()
    def timeoutHours = ((cfg.timeoutHours ?: 24) as int)
    def extraNotice = (cfg.extraNotice ?: '').toString().trim()

    // 兼容 Restart from Stage 或旧构建：审批前再次确保存在有效发布说明与申请人
    def req = requesterInfo()
    if (!env.CD_REQUESTER_NAME) {
        env.CD_REQUESTER_ID = req.id ?: ''
        env.CD_REQUESTER_NAME = req.name ?: (env.STARTER ?: '未知')
    }
    if (!env.CD_REQUESTED_AT) {
        env.CD_REQUESTED_AT = nowCn()
    }
    def note = normalizeNote(cfg.containsKey('releaseNote') ? cfg.releaseNote : (env.CD_RELEASE_NOTE ?: params['RELEASE_NOTE']))
    if (!isValidNote(note)) {
        env.CD_PROD_APPROVAL_STATUS = 'BLOCKED_NO_RELEASE_NOTE'
        appendAuditRecord([
            event         : 'BLOCKED_NO_RELEASE_NOTE',
            approvalStatus: 'BLOCKED',
            deployResult  : 'NOT_DEPLOYED',
            project       : project,
            target        : target,
            branch        : branch,
            version       : version,
            image         : image,
            releaseNote   : '',
            reason        : '审批前校验未找到有效的发布说明',
        ])
        error('未找到有效的「发布说明」（为空或仅空白字符），不允许审批发布正式服。请重新提交正式发布申请并填写发布说明。')
    }
    env.CD_RELEASE_NOTE = note

    def allowed = approvers()
    if (!allowed) {
        env.CD_PROD_APPROVAL_STATUS = 'BLOCKED_NO_APPROVER'
        error('没有可批准正式发布的管理员账号。请检查全局 admin 角色或任务「正式环境发布」权限。')
    }
    def allowedList = allowed.split(',').collect { it.trim() }.findAll { it }

    def lines = [
        '【正式发布审批】',
        "项目：${project}（${target}）",
        "版本：${branch ? branch + ' @ ' : ''}${version ?: '未知'}",
        "申请人：${env.CD_REQUESTER_NAME ?: '未知'}",
        "发布说明：${note.contains('\n') ? '\n' + note : note}",
    ]
    if (extraNotice) {
        lines << extraNotice
    }
    lines << '请确认测试服已验收；失败只回滚镜像，库表不自动回退。'
    def msg = lines.join('\n')

    def inputArgs = [
        message           : msg,
        ok                : okText,
        submitter         : allowed,
        submitterParameter: 'PROD_APPROVER',
    ]
    if (cfg.parameters instanceof List && !cfg.parameters.isEmpty()) {
        inputArgs.parameters = cfg.parameters
    }

    def res
    try {
        res = timeout(time: timeoutHours, unit: 'HOURS') {
            input(inputArgs)
        }
    } catch (org.jenkinsci.plugins.workflow.steps.FlowInterruptedException e) {
        def isTimeout = isTimeoutInterruption(e)
        def status = isTimeout ? 'TIMEOUT' : 'REJECTED'
        def aborter = interruptionUser(e)
        env.CD_PROD_APPROVED = 'false'
        env.CD_PROD_APPROVAL_STATUS = status
        env.CD_PROD_APPROVER_ID = aborter.id ?: ''
        env.CD_PROD_APPROVER = aborter.name ?: ''
        env.CD_PROD_APPROVED_AT = nowCn()
        appendAuditRecord([
            event         : status,
            approvalStatus: status,
            deployResult  : 'NOT_DEPLOYED',
            project       : project,
            target        : target,
            branch        : branch,
            version       : version,
            image         : image,
            releaseNote   : note,
            reason        : isTimeout ? "审批超时（${timeoutHours} 小时）" : '审批被拒绝或取消',
        ])
        throw e
    }

    def approverId = (res instanceof Map ? res['PROD_APPROVER'] : res)?.toString()?.trim() ?: ''
    if (!approverId) {
        env.CD_PROD_APPROVED = 'false'
        env.CD_PROD_APPROVAL_STATUS = 'BLOCKED_NO_APPROVER_ID'
        error('审批结果异常：未获取到审批人身份，禁止发布正式服。')
    }
    if (!allowedList.contains(approverId)) {
        env.CD_PROD_APPROVED = 'false'
        env.CD_PROD_APPROVAL_STATUS = 'BLOCKED_UNAUTHORIZED'
        appendAuditRecord([
            event         : 'BLOCKED_UNAUTHORIZED',
            approvalStatus: 'BLOCKED',
            deployResult  : 'NOT_DEPLOYED',
            project       : project,
            target        : target,
            branch        : branch,
            version       : version,
            image         : image,
            releaseNote   : note,
            reason        : "审批人 ${approverId} 不在允许名单内",
        ])
        error("审批人 ${approverId} 不在管理员审批名单内，禁止发布正式服。")
    }

    def approverName = resolveUserDisplayName(approverId) ?: approverId
    def approvedAt = nowCn()
    env.CD_PROD_APPROVED = 'true'
    env.CD_PROD_APPROVAL_STATUS = 'APPROVED'
    env.CD_PROD_APPROVER_ID = approverId
    env.CD_PROD_APPROVER = approverName
    env.CD_PROD_APPROVED_AT = approvedAt

    appendAuditRecord([
        event         : 'APPROVED',
        approvalStatus: 'APPROVED',
        deployResult  : 'PENDING',
        project       : project,
        target        : target,
        branch        : branch,
        version       : version,
        image         : image,
        releaseNote   : note,
    ])
    return [
        approverId : approverId,
        approver   : approverName,
        approvedAt : approvedAt,
        releaseNote: note,
        inputResult: res,
    ]
}

/**
 * 部署正式服前的强制二次校验（防 Restart from Stage 跳过审批 / 绕过门禁）。
 */
def assertApproved(Map cfg = [:]) {
    def deployStages = []
    if (cfg.deployStage instanceof List) {
        deployStages.addAll(cfg.deployStage.collect { it.toString() })
    } else if (cfg.deployStage) {
        deployStages << cfg.deployStage.toString()
    } else {
        deployStages << '部署正式服'
    }

    def restartedOrigin = restartOriginStage()
    if (restartedOrigin && deployStages.contains(restartedOrigin)) {
        appendAuditRecord([
            event         : 'BLOCKED_RESTART_BYPASS',
            approvalStatus: 'BLOCKED',
            deployResult  : 'NOT_DEPLOYED',
            project       : (cfg.project ?: env.JOB_BASE_NAME ?: env.JOB_NAME ?: '').toString(),
            target        : (cfg.target ?: env.CD_PROD_TARGET ?: 'prod').toString(),
            branch        : (cfg.branch ?: env.CD_BRANCH ?: '').toString(),
            version       : (cfg.version ?: env.GIT_SHA ?: '').toString(),
            releaseNote   : normalizeNote(env.CD_RELEASE_NOTE),
            reason        : "禁止直接从阶段「${restartedOrigin}」Restart 以跳过审批",
        ])
        error("禁止通过 Restart from Stage 直接从「${restartedOrigin}」执行正式部署（会跳过审批）。请改选审批阶段重新审批。")
    }

    if (env.CD_PROD_APPROVED != 'true' || !(env.CD_PROD_APPROVER_ID ?: '').toString().trim()) {
        error('未通过管理员审批（缺少审批记录），禁止执行正式环境部署。')
    }
    if (!isValidNote(env.CD_RELEASE_NOTE)) {
        error('缺少有效的「发布说明」，禁止执行正式环境部署。')
    }
}

/** 记录最终发布结果（控制台 + 持久 JSONL + 可选归档 JSON）。 */
def recordResult(String result, Map cfg = [:]) {
    def isProd = (env.CD_TRACK == 'prod') || (cfg.force == true)
    if (!isProd) {
        return
    }
    def payload = appendAuditRecord([
        event         : 'RESULT',
        approvalStatus: (env.CD_PROD_APPROVAL_STATUS ?: (env.CD_PROD_APPROVED == 'true' ? 'APPROVED' : 'UNKNOWN')).toString(),
        deployResult  : result,
        project       : (cfg.project ?: env.JOB_BASE_NAME ?: env.JOB_NAME ?: '').toString(),
        target        : (cfg.target ?: env.CD_PROD_TARGET ?: 'prod').toString(),
        branch        : (cfg.branch ?: env.CD_BRANCH ?: '').toString(),
        version       : (cfg.version ?: env.GIT_SHA ?: '').toString(),
        image         : (cfg.image ?: env.CD_PROD_IMAGE ?: '').toString(),
        releaseNote   : normalizeNote(env.CD_RELEASE_NOTE ?: params['RELEASE_NOTE']),
    ])
    if (cfg.archive == true && payload) {
        try {
            def json = groovy.json.JsonOutput.prettyPrint(groovy.json.JsonOutput.toJson(payload))
            writeFile file: 'prod-release-audit.json', text: json
            archiveArtifacts artifacts: 'prod-release-audit.json', allowEmptyArchive: true
        } catch (Throwable ignored) {
        }
    }
}

/** 返回短版发布说明（供构建描述 / 钉钉卡片）。 */
@NonCPS
def noteSummary(int maxLen = 120) {
    def n = normalizeNote(env.CD_RELEASE_NOTE ?: params['RELEASE_NOTE']).replaceAll(/\s+/, ' ')
    if (!n) {
        return ''
    }
    return n.length() > maxLen ? (n.substring(0, maxLen) + '…') : n
}

@NonCPS
def restartOriginStage() {
    try {
        for (def c : currentBuild.rawBuild.getCauses()) {
            if (c.getClass().getName() == 'org.jenkinsci.plugins.pipeline.modeldefinition.causes.RestartDeclarativePipelineCause') {
                return (c.originStage ?: '').toString().trim()
            }
        }
    } catch (Throwable ignored) {
    }
    return ''
}

@NonCPS
def isTimeoutInterruption(Throwable e) {
    try {
        def causes = e.getCauses()
        for (def c : causes) {
            def cn = c.getClass().getName()
            if (cn.contains('ExceededTimeout')) {
                return true
            }
        }
    } catch (Throwable ignored) {
    }
    return false
}

@NonCPS
def interruptionUser(Throwable e) {
    try {
        def causes = e.getCauses()
        for (def c : causes) {
            if (c instanceof jenkins.model.CauseOfInterruption.UserInterruption) {
                def id = c.getUser()?.getId() ?: ''
                def name = c.getUser()?.getDisplayName() ?: c.getUser()?.getFullName() ?: id
                return [id: id.toString(), name: name.toString()]
            }
        }
    } catch (Throwable ignored) {
    }
    return [id: '', name: '']
}

@NonCPS
def resolveUserDisplayName(String id) {
    def raw = (id ?: '').toString().trim()
    if (!raw) {
        return ''
    }
    try {
        def u = hudson.model.User.getById(raw, false)
        def dn = (u?.getDisplayName() ?: u?.fullName ?: '').toString().trim()
        if (dn && dn != raw && !(dn ==~ /(?i)^[0-9A-Za-z_-]{20,}$/)) {
            return dn
        }
    } catch (Throwable ignored) {
    }
    return raw
}

@NonCPS
def appendAuditRecord(Map data) {
    def record = [
        timestamp     : nowCn(),
        event         : (data.event ?: '').toString(),
        job           : (env.JOB_NAME ?: '').toString(),
        project       : (data.project ?: '').toString(),
        buildNumber   : (env.BUILD_NUMBER ?: '').toString(),
        buildUrl      : (env.BUILD_URL ?: '').toString(),
        env           : 'prod',
        target        : (data.target ?: '').toString(),
        branch        : (data.branch ?: '').toString(),
        version       : (data.version ?: '').toString(),
        image         : (data.image ?: '').toString(),
        requesterId   : (env.CD_REQUESTER_ID ?: '').toString(),
        requesterName : (env.CD_REQUESTER_NAME ?: env.STARTER ?: '').toString(),
        requestedAt   : (env.CD_REQUESTED_AT ?: '').toString(),
        releaseNote   : (data.releaseNote ?: '').toString(),
        approvalStatus: (data.approvalStatus ?: '').toString(),
        approverId    : (env.CD_PROD_APPROVER_ID ?: '').toString(),
        approverName  : (env.CD_PROD_APPROVER ?: '').toString(),
        approvedAt    : (env.CD_PROD_APPROVED_AT ?: '').toString(),
        deployResult  : (data.deployResult ?: '').toString(),
        reason        : (data.reason ?: '').toString(),
    ]
    def line = groovy.json.JsonOutput.toJson(record)
    try {
        echo "PROD_RELEASE_AUDIT ${line}"
    } catch (Throwable ignored) {
    }
    try {
        def job = currentBuild.rawBuild.parent
        def f = new File(job.rootDir, 'prod-release-audit.jsonl')
        synchronized (f.canonicalPath.intern()) {
            f.append(line + '\n', 'UTF-8')
        }
    } catch (Throwable ignored) {
    }
    return record
}
