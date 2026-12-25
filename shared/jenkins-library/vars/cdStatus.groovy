// CD 构建标题、描述、状态的统一收口（所有 *CdPipeline 经 cdCore 共用）。
//
// 状态（env.CD_STATUS）：
//   构建中      代码检出时写入
//   待审批      部署测试完成，进入发布审批
//   部署中      审批通过
//   发布成功 / 部分成功（备用服失败）/ 发布失败 / 审批拒绝 / 审批超时 / 人工取消    post 统一写入
//
// 标题：#125 测试发布 · 8ac23de、#126 生产发布 · 8ac23de
// 描述固定字段：发布环境｜分支｜Commit｜发布人｜审批人｜发布说明（截断 80 字）｜结果｜构建耗时｜审批等待
//
// 用法：
//   cdStatus.update('构建中')            中间状态，重写标题和描述
//   cdStatus.finish('aborted' | 'failure' | 'unstable' | 'success')   终态
//   cdStatus.label(kind)             只算终态文案（供通知、审计复用）
//
// 区分审批超时 / 拒绝：prodApprovalGate 写的 env.CD_PROD_APPROVAL_STATUS（REJECTED / TIMEOUT）。
// 备用服：env.CD_BACKUP_TARGET 非空且 env.CD_BACKUP_DEPLOYED != 'true' 即失败。
// BACKUP_ONLY（env.CD_BACKUP_ONLY=true）只发了备用服，文案里不出现「主服已发布」。

def call(String kind) {
    return finish(kind)
}

def label(String kind) {
    def approval = (env.CD_PROD_APPROVAL_STATUS ?: '').toString()
    def backupOnly = env.CD_BACKUP_ONLY == 'true'
    switch (kind) {
        case 'aborted':
            if (approval == 'REJECTED') {
                return '审批拒绝'
            }
            if (approval == 'TIMEOUT') {
                return '审批超时'
            }
            return '人工取消'
        case 'unstable':
            if (backupOnly) {
                return '仅备用服：失败，待补发'
            }
            def backupTarget = (env.CD_BACKUP_TARGET ?: '').toString()
            def backupFailed = backupTarget && env.CD_BACKUP_DEPLOYED != 'true'
            def tagFailed = env.CD_GIT_TAG_FAILED == 'true'
            if (backupFailed && tagFailed) {
                return '部分成功（备用服失败、git tag 失败）'
            }
            if (backupFailed) {
                return '部分成功（备用服失败）'
            }
            if (tagFailed) {
                return '生产已发布，git tag 失败'
            }
            return '部分成功'
        case 'failure':
            return backupOnly ? '仅备用服：发布失败' : '发布失败'
        case 'success':
            return backupOnly ? '仅备用服：发布成功' : '发布成功'
        default:
            return ''
    }
}

/** 中间状态：构建中 / 待审批 / 部署中。 */
def update(String state) {
    env.CD_STATUS = state
    refresh(state)
}

def finish(String kind) {
    def text = label(kind)
    if (!text) {
        return ''
    }
    env.CD_STATUS = text
    refresh(text)
    return text
}

/** 按当前 env 重写标题和描述。 */
def refresh(String state) {
    def sha = (env.GIT_SHA ?: '').toString().take(7)
    def prod = env.CD_TRACK == 'prod'
    def kindText = env.CD_BACKUP_ONLY == 'true' ? '备用服发布' : (prod ? '生产发布' : '测试发布')
    if (sha || env.CD_TRACK) {
        currentBuild.displayName = "#${env.BUILD_NUMBER} ${kindText}" + (sha ? " · ${sha}" : '')
    }
    currentBuild.description = describe(state)
}

def describe(String state) {
    def sha = (env.GIT_SHA ?: '').toString().take(7)
    def parts = []
    if (env.CD_TRACK) {
        parts << "发布环境 ${env.CD_TRACK == 'prod' ? '生产环境' : '测试环境'}"
    }
    if (env.CD_BRANCH) {
        parts << "分支 ${env.CD_BRANCH}"
    }
    if (sha) {
        parts << "Commit ${sha}"
    }
    def starter = (env.CD_REQUESTER_NAME ?: env.STARTER ?: '').toString().trim()
    if (starter) {
        parts << "发布人 ${starter}"
    }
    def approver = (env.CD_PROD_APPROVER ?: '').toString().trim()
    if (approver) {
        parts << "审批人 ${approver}"
    }
    def note = ''
    if (env.CD_TRACK == 'prod') {
        note = prodApprovalGate.noteSummary(80)
    }
    if (note) {
        parts << "发布说明 ${note}"
    }
    if (env.CD_DESC_EXTRA) {
        parts << env.CD_DESC_EXTRA.toString()
    }
    if (state) {
        parts << "结果 ${state}"
    }
    parts << "构建耗时 ${duration(System.currentTimeMillis() - currentBuild.startTimeInMillis)}"
    def wait = (env.CD_APPROVAL_WAIT_SEC ?: '').toString()
    if (wait && wait.isNumber()) {
        parts << "审批等待 ${duration(new BigDecimal(wait).longValue() * 1000L)}"
    }
    return parts.join('｜')
}

def duration(long ms) {
    long s = Math.max(0L, (long) (ms / 1000))
    if (s < 60) {
        return "${s}秒"
    }
    long m = (long) (s / 60)
    if (m < 60) {
        return "${m}分${s % 60}秒"
    }
    return "${(long) (m / 60)}时${m % 60}分"
}
