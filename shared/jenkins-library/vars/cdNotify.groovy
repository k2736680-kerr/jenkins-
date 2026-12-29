/**
 * CD 钉钉通知 · 所有项目共用的文案模板。
 *
 * goCdPipeline / phpCdPipeline（以及以后的 nodeCd 等）都只调这里：
 *     cdNotify('testDeployed', [credentialId: dingtalkCredential, project: projectName])
 * 版式（颜色、标题长度、按钮、@人）在 dingCard；「每个事件说什么」只在本文件。
 * 改通知 = 只改本文件，所有项目下次构建同时生效。不要再在各流水线里手写 rows/headline。
 *
 * 依赖的 env（各流水线已统一设置）：
 *   CD_BRANCH / CD_TRACK(test|prod) / CD_ENV_LABEL(测试|正式分支|正式) / CD_VERIFY_OK / CD_TEST_DEPLOYED
 *   GIT_SHA / GIT_SUBJECT / GIT_AUTHOR / GIT_MERGER / CD_PROD_APPROVER / STARTER
 *
 * 事件：
 *   testAuto      测试发布 → 测试环境已部署
 *   testDeployed  生产发布 → 测试环境部署成功，待发布审批
 *   prodDeployed  生产发布 → 生产环境部署成功（配了 backup 时一并汇报备用服）
 *   failure       任一阶段失败
 *   aborted       取消
 *   auditFailed   审计写入失败运维提醒（args.sink / args.err），不影响发布结果
 */
def call(String event, Map args = [:]) {
    def branch = txt(env.CD_BRANCH) ?: txt(env.GIT_BRANCH_NAME)
    def track = txt(env.CD_TRACK)
    def sha = txt(env.GIT_SHA).take(7)
    def subject = txt(env.GIT_SUBJECT)
    def author = txt(env.GIT_AUTHOR)
    def merger = txt(env.GIT_MERGER)
    def approver = txt(env.CD_PROD_APPROVER)
    // 触发人：谁让这次构建跑起来的。Jenkins 上点的显示他的名字；webhook / 定时显示来源。
    def trigger = triggerName()
    def card

    def migSummary = txt(env.CD_MIGRATION_SUMMARY)
    def migUrl = txt(env.CD_MIGRATION_URL)
    def migRow = migSummary ? ['库表变更', migUrl ? "${migSummary}（[查看SQL](${migUrl})）" : migSummary] : null
    def requester = txt(env.CD_REQUESTER_NAME)
    def approvedAt = txt(env.CD_PROD_APPROVED_AT)
    def releaseNote = txt(env.CD_RELEASE_NOTE).replaceAll(/\s+/, ' ')
    if (releaseNote.length() > 120) {
        releaseNote = releaseNote.substring(0, 120) + '…'
    }

    switch (event) {
        case 'testAuto':
            def autoRows = [['合分支', merger], ['版本', sha], ['说明', subject]]
            if (migRow) {
                autoRows << migRow
            }
            card = [
                result  : 'success',
                envName : "${branch}→测试环境",
                headline: "【${branch} → 测试环境】已部署",
                who     : author ?: '未知',
                whoLabel: '写代码',
                rows    : autoRows,
            ]
            break
        case 'testDeployed':
            def tdRows = merger ? [['写代码', author], ['版本', sha], ['说明', subject]] : [['版本', sha], ['说明', subject]]
            if (requester) {
                tdRows << ['申请人', requester]
            }
            if (releaseNote) {
                tdRows << ['发布说明', releaseNote]
            }
            if (migRow) {
                tdRows << migRow
            }
            card = [
                result  : 'success',
                envName : "${branch}→测试环境·待审批",
                headline: "【${branch} → 测试环境】部署成功，待发布审批",
                who     : merger ?: (author ?: '未知'),
                whoLabel: merger ? '合分支' : '写代码',
                rows    : tdRows,
                tip     : '验收通过后，由管理员到 Jenkins 查看发布说明，在「发布审批」中批准。',
            ]
            break
        case 'prodDeployed':
            // 配了备用环境时，正式和备用一起汇报；备用失败要看得出来
            def backupTarget = txt(env.CD_BACKUP_TARGET)
            def backupOk = env.CD_BACKUP_DEPLOYED == 'true'
            def backupFailed = backupTarget && !backupOk
            def tagFailed = env.CD_GIT_TAG_FAILED == 'true'
            def tagName = txt(env.CD_GIT_TAG_NAME)
            def tagError = txt(env.CD_GIT_TAG_ERROR)
            def rows = [['版本', sha]]
            if (tagFailed) {
                rows << ['标签', tagError ? "失败（${tagError}）" : '失败']
            } else if (tagName) {
                rows << ['标签', tagName]
            }
            if (backupTarget) {
                rows << ['备用服', backupOk ? "成功（${backupTarget}）" : "失败（${backupTarget}，待补发）"]
            }
            if (releaseNote) {
                rows << ['发布说明', releaseNote]
            }
            if (subject) {
                rows << ['提交说明', subject]
            }
            if (merger) {
                rows << ['合分支', merger]
            }
            if (author) {
                rows << ['写代码', author]
            }
            def prodApplicant = requester ?: trigger
            if (prodApplicant) {
                rows << ['申请人', prodApplicant]
            }
            if (trigger && prodApplicant && trigger != prodApplicant) {
                rows << ['点构建', trigger]
            }
            def approverShortTime = approvedAt ? approvedAt.replaceFirst(/^\d{4}-\d{2}-\d{2}\s+/, '') : ''
            def approverText = (approver ?: '未知') + (approverShortTime ? "（${approverShortTime}）" : '')
            rows << ['审批人', approverText]
            if (env.CD_BACKUP_ONLY == 'true') {
                // 只发备用服：生产环境没动，文案里不能出现「生产环境已发布」
                card = [
                    result  : backupFailed ? 'fail' : 'success',
                    envName : "${branch}→备用服",
                    headline: backupFailed ? "【${branch} → 备用服】部署失败，生产环境未动" : "【${branch} → 备用服】部署成功，生产环境未动",
                    who     : txt(env.STARTER) ?: '未知',
                    whoLabel: '发起人',
                    rows    : [['版本', sha], ['备用服', backupOk ? "成功（${backupTarget}）" : "失败（${backupTarget}，待补发）"]],
                    tip     : backupFailed ? '请排查备用服后重新「只发备用服」。' : '',
                ]
                break
            }
            card = [
                result  : backupFailed ? 'fail' : 'success',
                envName : backupTarget ? "${branch}→生产环境+备用" : "${branch}→生产环境",
                headline: backupFailed ? "【${branch} → 生产环境】成功，备用服失败" :
                          (backupTarget ? "【${branch} → 生产环境 + 备用服】部署成功" : "【${branch} → 生产环境】部署成功"),
                who     : '',
                whoLabel: '审批人',
                rows    : rows,
                tip     : backupFailed ? '生产环境已上线；备用服失败，请人工补发。' : '',
            ]
            break
        case 'failure':
            def label = txt(env.CD_ENV_LABEL)
            def verified = env.CD_VERIFY_OK == 'true'
            def envName
            def headline
            if (label == '正式') {
                envName = "${branch}→生产环境"
                headline = "【${branch} → 生产环境】部署失败"
            } else if (verified) {
                envName = track == 'prod' ? "${branch}→测试环境·待审批" : "${branch}→测试环境"
                headline = "【${branch} → 测试环境】部署失败"
            } else {
                envName = branch ? "${branch}·验证" : '验证'
                headline = '验证失败，还没有部署'
            }
            def failWhoLabel = approver ? '审批人' : (merger ? '合分支' : (author ? '写代码' : '发起人'))
            def failRows = []
            if (failWhoLabel != '写代码') {
                failRows << ['写代码', author]
            }
            if (failWhoLabel != '合分支') {
                failRows << ['合分支', merger]
            }
            failRows.addAll([['版本', sha], ['说明', subject]])
            if (track == 'prod' && releaseNote) {
                failRows << ['发布说明', releaseNote]
            }
            card = [
                result  : 'fail',
                envName : envName,
                headline: headline,
                who     : approver ?: (merger ?: (author ?: (txt(env.STARTER) ?: '未知'))),
                whoLabel: failWhoLabel,
                rows    : failRows,
                tip     : verified ? '镜像会回滚；库表迁移不自动撤销。' : '',
            ]
            break
        case 'aborted':
            def approvalStatus = txt(env.CD_PROD_APPROVAL_STATUS)
            def phase = env.CD_TEST_DEPLOYED == 'true' ? '发布审批' : (track == 'prod' ? '生产发布的测试部署' : '测试环境部署')
            def envName = txt(env.CD_ENV_LABEL) == '正式' ? "${branch}→生产环境" : (track == 'prod' ? "${branch}→测试环境·待审批" : "${branch}→测试环境")
            def abortHeadline = approvalStatus == 'REJECTED'
                ? "发布审批被拒绝【${branch ?: track}】，未发布"
                : (approvalStatus == 'TIMEOUT'
                    ? "发布审批已超时【${branch ?: track}】，未发布"
                    : "已取消【${branch ?: track}】，停在${phase}")
            def abortRows = [['合分支', merger], ['写代码', author], ['版本', sha], ['说明', subject]]
            if (track == 'prod' && requester) {
                abortRows << ['申请人', requester]
            }
            if (track == 'prod' && releaseNote) {
                abortRows << ['发布说明', releaseNote]
            }
            if (approvalStatus in ['REJECTED', 'TIMEOUT'] && approver) {
                abortRows << ['操作人', approver]
            }
            card = [
                result  : 'cancel',
                envName : envName,
                headline: abortHeadline,
                who     : txt(env.STARTER) ?: 'GitHub/系统',
                whoLabel: '发起人',
                rows    : abortRows,
            ]
            break
        case 'auditFailed':
            card = [
                result  : 'info',
                envName : '审计告警',
                headline: '生产发布审计写入失败，发布结果不受影响',
                who     : txt(env.STARTER) ?: '未知',
                whoLabel: '发起人',
                rows    : [['版本', sha], ['失败位置', "sink=${txt(args.sink)}"], ['错误', txt(args.err)], ['构建', txt(env.BUILD_URL)]],
                tip     : '请运维检查 /var/jenkins_home/audit 与任务目录磁盘权限。',
            ]
            break
        case 'gitTagFailed':
            card = [
                result  : 'info',
                envName : 'Tag告警',
                headline: "生产已发布，git tag 失败（${txt(args.tagName) ?: ('prod-' + sha)}）",
                who     : txt(env.CD_PROD_APPROVER) ?: (txt(env.STARTER) ?: '未知'),
                whoLabel: '审批人',
                rows    : [['版本', sha], ['标签', txt(args.tagName)], ['原因', txt(args.reason)], ['构建', txt(env.BUILD_URL)]],
                tip     : '生产环境已上线；请检查凭据写权限、tag 保护规则或审批人 Jenkins 邮箱后补打 tag。',
            ]
            break
        default:
            echo "cdNotify: 未知事件 ${event}，跳过"
            return
    }

    // 每张卡片都写触发人；提交人是机器时，找人看触发人（prodDeployed 已按顺序放在人员分组中）
    def hasPersonRow = (card.rows ?: []).any { it instanceof List && it[0] in ['点构建', '申请人'] }
    if (trigger && !(event == 'prodDeployed' && env.CD_BACKUP_ONLY != 'true' && hasPersonRow) && !hasPersonRow) {
        card.rows = [['点构建', trigger]] + (card.rows ?: [])
    }
    card.credentialId = txt(args.credentialId) ?: 'dingtalk-webhook'
    card.project = txt(args.project) ?: 'app'
    // @ 真人：提交人是真人就 @ 提交人，否则 @ 触发人（Jenkins 用户）
    def atWho = (author && env.GIT_AUTHOR_IS_BOT != 'true') ? author : txt(env.STARTER)
    card.atKeys = atWho ? [atWho] : []
    try {
        dingCard(card)
    } catch (Throwable t) {
        // 通知失败不影响发布结果
        echo "cdNotify(${event}) skipped: ${t}"
    }
}

/** Jenkins 上点的：显示名；webhook 等远程触发：「自动（来源）」；都没有：空。 */
def triggerName() {
    def starter = txt(env.STARTER)
    if (starter) {
        return starter
    }
    try {
        def remote = currentBuild.getBuildCauses('hudson.model.Cause$RemoteCause')
        if (remote) {
            def note = txt(remote[0].shortDescription).replaceFirst(/(?s)^.*with note:\s*/, '')
            return "自动（${note.take(40) ?: 'webhook'}）"
        }
        def scm = currentBuild.getBuildCauses()
        if (scm) {
            return "自动（${txt(scm[0].shortDescription).take(40) ?: '系统'}）"
        }
    } catch (Throwable ignored) {
    }
    return ''
}

def txt(Object raw) {
    def t = raw?.toString()?.trim()
    return (t && t != 'null') ? t : ''
}
