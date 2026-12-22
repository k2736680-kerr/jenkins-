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
 *   GIT_SHA / GIT_SUBJECT / GIT_AUTHOR / GIT_MERGER / CD_PROD_APPROVER / STARTER / CD_PR_NUMBER
 *
 * 事件：
 *   testAuto      测服轨道 → 测试服已部署（人手动点发布）
 *   prPending     PR → 正式分支，验证通过，待点「发布到测试服」（args.prodBranch）
 *   testDeployed  正式分支 → 测试服部署成功，待发正式服
 *   prodDeployed  正式分支 → 正式服部署成功（配了 backup 时一并汇报备用服）
 *   failure       任一阶段失败
 *   aborted       取消
 *   mergeFailed   PR 合并失败（args.prNumber / args.prodBranch / args.reason）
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
                envName : "${branch}→测试服",
                headline: "【${branch} → 测试服】已部署",
                who     : author ?: '未知',
                whoLabel: '写代码',
                rows    : autoRows,
            ]
            break
        case 'prPending':
            def pb = txt(args.prodBranch) ?: 'master'
            card = [
                result  : 'success',
                envName : "PR→${pb}·待测发",
                headline: "【PR → ${pb}】验证通过，待点「发布到测试服」",
                who     : author ?: '未知',
                whoLabel: '写代码',
                rows    : [['PR', "#${txt(env.CD_PR_NUMBER)}"], ['版本', sha], ['说明', subject]],
                tip     : '点 Jenkins「发布到测试服」后才会合并并部署。',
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
                envName : "${branch}→测试服·待正式",
                headline: "【${branch} → 测试服】部署成功，待管理员审批正式服",
                who     : merger ?: (author ?: '未知'),
                whoLabel: merger ? '合分支' : '写代码',
                rows    : tdRows,
                tip     : '验收通过后，由管理员到 Jenkins 查看发布说明并审批「发布正式服」。',
            ]
            break
        case 'prodDeployed':
            // 配了备用环境时，正式和备用一起汇报；备用失败要看得出来
            def backupTarget = txt(env.CD_BACKUP_TARGET)
            def backupOk = env.CD_BACKUP_DEPLOYED == 'true'
            def backupFailed = backupTarget && !backupOk
            def rows = [['合分支', merger], ['写代码', author], ['版本', sha], ['说明', subject]]
            if (requester) {
                rows << ['申请人', requester]
            }
            if (releaseNote) {
                rows << ['发布说明', releaseNote]
            }
            if (approvedAt) {
                rows << ['审批时间', approvedAt]
            }
            if (backupTarget) {
                rows << ['备用服', backupOk ? "成功（${backupTarget}）" : "失败（${backupTarget}，待补发）"]
            }
            card = [
                result  : backupFailed ? 'fail' : 'success',
                envName : backupTarget ? "${branch}→正式服+备用" : "${branch}→正式服",
                headline: backupFailed ? "【${branch} → 正式服】成功，备用服失败" :
                          (backupTarget ? "【${branch} → 正式服 + 备用服】部署成功" : "【${branch} → 正式服】部署成功"),
                who     : approver ?: '未知',
                whoLabel: '审批人',
                rows    : rows,
                tip     : backupFailed ? '正式已上线；备用服失败，请人工补发。' : '',
            ]
            break
        case 'failure':
            def label = txt(env.CD_ENV_LABEL)
            def verified = env.CD_VERIFY_OK == 'true'
            def envName
            def headline
            if (label == '正式') {
                envName = "${branch}→正式服"
                headline = "【${branch} → 正式服】部署失败"
            } else if (verified) {
                envName = track == 'prod' ? "${branch}→测试服·待正式" : "${branch}→测试服"
                headline = "【${branch} → 测试服】部署失败"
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
            def phase = env.CD_TEST_DEPLOYED == 'true' ? '正式发布审批' : (track == 'prod' ? '正式轨道部署' : '测试服部署')
            def envName = txt(env.CD_ENV_LABEL) == '正式' ? "${branch}→正式服" : (track == 'prod' ? "${branch}→测试服·待正式" : "${branch}→测试服")
            def abortHeadline = approvalStatus == 'REJECTED'
                ? "已拒绝/取消正式审批【${branch ?: track}】，未发布"
                : (approvalStatus == 'TIMEOUT'
                    ? "正式审批已超时【${branch ?: track}】，未发布"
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
        case 'mergeFailed':
            def pb = txt(args.prodBranch) ?: 'master'
            card = [
                result  : 'fail',
                envName : '合并',
                headline: "合并到 ${pb} 失败，未部署",
                who     : txt(env.CD_TEST_APPROVER) ?: '未知',
                whoLabel: '测发审批人',
                rows    : [['PR', "#${txt(args.prNumber)}"], ['分支', pb], ['原因', txt(args.reason) ?: 'unknown'], ['版本', sha]],
                tip     : '请到 GitHub 看 PR 是否有冲突，处理后可重新构建。',
            ]
            break
        default:
            echo "cdNotify: 未知事件 ${event}，跳过"
            return
    }

    // 每张卡片都写触发人；提交人是机器时，找人看触发人
    if (trigger && !(card.rows ?: []).any { it instanceof List && it[0] == '点构建' }) {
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
