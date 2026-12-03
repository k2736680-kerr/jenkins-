/**
 * 钉钉 actionCard。通知栏标题只放结果和项目名。人名只出现在正文。
 * GitHub 只作为机器人关键词放在标题末尾。
 * 正文里的名字只用显示名，unionId 只放进 at.atUserIds。
 *
 * 必须用独立跳转（btns），不能用 singleTitle/singleURL。
 * singleURL 是整体跳转：点正文也会打开链接，无法复制。
 * btns 只有点底部按钮才跳转。
 */
def call(Map opts = [:]) {
    def result = (opts.result ?: 'info').toString()
    def tone = [
        success: [label: '成功', icon: '✅', color: '#00B42A'],
        fail   : [label: '失败', icon: '❌', color: '#F53F3F'],
        wait   : [label: '等待操作', icon: '⏳', color: '#FF7D00'],
        cancel : [label: '已取消', icon: '⏹', color: '#86909C'],
        info   : [label: '通知', icon: '🔔', color: '#1677FF'],
    ][result] ?: [label: '通知', icon: '🔔', color: '#1677FF']

    def project = (opts.project ?: opts.projectName ?: 'app').toString()
    def envName = shown(opts.envName)
    def headline = shown(opts.headline ?: opts.status) ?: tone.label
    def whoLabel = shown(opts.whoLabel) ?: (result == 'wait' || result == 'cancel' ? '发起人' : '发布人')
    def who = shown(opts.who)
    def tip = (opts.tip ?: '').toString().trim()
    def now = new Date().format('MM-dd HH:mm', TimeZone.getTimeZone('Asia/Shanghai'))
    def buildNo = (env.BUILD_NUMBER ?: '').toString().trim()
    def reason = result == 'fail' ? (shown(opts.reason) ?: failureLine(currentBuild?.rawBuild)) : ''

    // 通知栏标题：结果 + 环境/轨道 + 项目，一眼分清 test→测 / master→测 / master→正式
    def scope = envName ?: tone.label
    def title = "${tone.icon} ${tone.label} · ${scope} · ${project} · GitHub"
    if (title.length() > 64) {
        def prefix = "${tone.icon} ${tone.label} · ${scope} · "
        def suffix = " · GitHub"
        def room = 64 - prefix.length() - suffix.length()
        def shortProject = room > 0 ? project.take(room) : project.take(12)
        title = "${prefix}${shortProject}${suffix}"
    }

    def people = resolveDingPeople(opts.atKeys instanceof List ? opts.atKeys : [])
    def atIds = people.findAll { it.id }.collect { it.id }.unique()
    def atLine = people.collect { it.name }.findAll { it }.unique().collect { "@${it}" }.join(' ')

    def md = new StringBuilder()
    md.append("### <font color=\"${tone.color}\">${tone.icon} ${tone.label} · ${project}</font>\n\n")
    md.append("**${headline}**\n\n")
    if (who) {
        md.append("- **${whoLabel}**：${who}\n")
    }
    // 环境只进通知栏标题（scope），正文不再重复写「环境」
    md.append("- **项目**：${project}")
    if (buildNo) {
        md.append("　#${buildNo}")
    }
    md.append('\n')
    def rows = opts.rows instanceof List ? opts.rows : []
    rows.each { row ->
        if (row instanceof List && row.size() >= 2) {
            def k = row[0]?.toString()?.trim()
            def v = shown(row[1])
            if (k && v) {
                md.append("- **${k}**：${v}\n")
            }
        }
    }
    if (buildNo) {
        md.append("- **时间**：${now}\n")
    }
    if (reason) {
        md.append("\n**原因**\n\n${reason}\n")
    }
    if (tip) {
        md.append("\n${tip}\n")
    }
    md.append('\nGitHub')
    if (atLine) {
        md.append("\n\n${atLine}")
    }

    def btnTitle = (opts.btnTitle ?: '查看构建日志').toString()
    def btnUrl = (opts.btnUrl ?: "${env.BUILD_URL ?: ''}console").toString()
    def actionUrl = btnUrl
    if (btnUrl.startsWith('http')) {
        actionUrl = 'dingtalk://dingtalkclient/page/link?url=' + java.net.URLEncoder.encode(btnUrl, 'UTF-8')
    }
    def credentialId = (opts.credentialId ?: 'dingtalk-webhook').toString()
    def payload = [
        msgtype   : 'actionCard',
        actionCard: [
            title         : title,
            text          : md.toString(),
            btnOrientation: '0',
            // 独立跳转：只点这个按钮才打开日志。不要再加 singleURL。
            btns          : [
                [
                    title    : btnTitle,
                    actionURL: actionUrl,
                ],
            ],
        ],
        at        : [
            atUserIds: atIds,
            atMobiles: [],
            isAtAll  : false,
        ],
    ]
    writeFile file: 'dingtalk-cd.json', text: groovy.json.JsonOutput.toJson(payload)
    withCredentials([string(credentialsId: credentialId, variable: 'DINGTALK_WEBHOOK')]) {
        sh '''
            set +x
            set -euo pipefail
            resp=$(curl -sS -m 30 -H "Content-Type: application/json;charset=utf-8" --data-binary @dingtalk-cd.json "$DINGTALK_WEBHOOK")
            echo "$resp" | grep -o '"errcode":[0-9-]*' || true
            echo "$resp" | grep -q '"errcode":0'
        '''
    }
}

def shown(Object raw) {
    def t = raw?.toString()?.trim()
    if (!t || t == 'null') {
        return ''
    }
    if (t ==~ /(?i)^[0-9A-Za-z_-]{20,}$/) {
        def name = clickName(t)
        return name ?: ''
    }
    return t
}

def resolveDingPeople(List keys) {
    def out = []
    def seen = [] as Set
    (keys ?: []).each { raw ->
        def person = dingPerson(raw?.toString())
        if (person?.name || person?.id) {
            def key = person.id ?: "name:${person.name}"
            if (!seen.contains(key)) {
                seen << key
                out << person
            }
        }
    }
    return out
}

def dingPerson(String key) {
    def raw = key?.toString()?.trim()
    if (!raw || raw in ['GitHub/系统', '未知', 'SYSTEM', 'jenkins-bot', 'github-actions[bot]']) {
        return null
    }
    if (raw.equalsIgnoreCase('admin')) {
        return [id: null, name: 'admin']
    }
    if (raw ==~ /(?i)^[0-9A-Za-z_-]{20,}$/) {
        def name = clickName(raw)
        return [id: raw, name: name ?: '']
    }
    try {
        def u = hudson.model.User.getById(raw, false)
        if (u == null) {
            // 只精确匹配全名/id。禁止 startsWith：否则 kerr 会误命中 kerr-ai。
            def lower = raw.toLowerCase()
            def all = hudson.model.User.getAll()
            def exact = all.findAll { x ->
                def fn = (x?.fullName ?: '').toLowerCase()
                return (x?.id ?: '') == raw || fn == lower
            }
            // 同名时优先钉钉 OIDC 长 id（真·登录账号）
            u = exact.find { it.id ==~ /(?i)^[0-9A-Za-z_-]{20,}$/ } ?: (exact ? exact[0] : null)
        }
        if (u != null) {
            def name = clickName(u.id) ?: (u.fullName ?: raw).toString().trim()
            if (name ==~ /(?i)^[0-9A-Za-z_-]{20,}$/) {
                name = ''
            }
            def id = (u.id ==~ /(?i)^[0-9A-Za-z_-]{20,}$/) ? u.id : null
            if (u.id in ['admin', 'SYSTEM']) {
                return [id: null, name: name ?: 'admin']
            }
            return [id: id, name: name]
        }
    } catch (Throwable ignored) {
    }
    return [id: null, name: raw]
}

/** 连接类错误：ssh 超时、拒绝、DNS 解析失败等 */
@NonCPS
def isConnError(String low) {
    return low.contains('deploy_failed') || low.contains('timed out') || low.contains('connection refused') ||
        low.contains('could not resolve') || low.contains('no route to host') || low.contains('dial tcp') ||
        low.startsWith('ssh:')
}

@NonCPS
def failureLine(build) {
    if (build == null) {
        return ''
    }
    try {
        def picked = []
        build.getLog(800).each { line ->
            def s = line?.toString() ?: ''
            s = s.replaceAll(/\u001B\[[0-9;]*m/, '')
            s = s.replaceAll(/^\[[^\]]+\]\s*/, '').trim()
            if (!s) {
                return
            }
            def low = s.toLowerCase()
            if (low.contains('webhook') || low.contains('token') || low.contains('password') || low.contains('authorization') || low.contains('config_b64') || low.contains('secret')) {
                return
            }
            if (s.startsWith('[Pipeline]') || s.startsWith('+ ') || s.contains('errcode')) {
                return
            }
            // Pipeline 后续 stage 的 skipped 文案会掩盖真正错误，不能当原因
            if (low.contains('skipped due to earlier failure')) {
                return
            }
            // docker push/pull 进度行和结尾行不是原因
            if (s ==~ /^[0-9a-f]{12}: .*/ || s.startsWith('Finished:')) {
                return
            }
            // 审批提示里有「失败」二字，不是原因
            if (s.contains('正式环境发布权限') || s.contains('不需要请 Abort') || s.contains('库表迁移不自动')) {
                return
            }
            def useful = s.contains('失败') || low.contains('error') || low.contains('failure') || low.contains('exit code') || s.contains('Exception') ||
                low.contains('does not satisfy') || low.contains('problem ') || low.contains('lock file') || low.contains('your php version') ||
                low.contains('sqlstate') || low.contains('rollback_failed') || low.contains('health check failed') ||
                isConnError(low)
            if (useful) {
                picked << s.replaceAll(/sha256:[0-9a-f]{12,}/, 'sha256:…').take(240)
            }
        }
        if (!picked) {
            return ''
        }
        // 优先更具体的依赖/平台错误，再退回其它错误行
        def conn = picked.reverse().find { row -> isConnError(row.toLowerCase()) }
        if (conn) {
            return conn
        }
        def preferred = picked.reverse().find { row ->
            def r = row.toLowerCase()
            return r.contains('does not satisfy') || r.contains('problem ') || r.contains('lock file') ||
                r.contains('your php version') || r.contains('health check') || r.contains('permission denied') ||
                r.contains('sqlstate') || r.contains('rollback_failed') || r.contains('migrate')
        }
        def specific = preferred ?: picked.reverse().find { row -> !row.contains('script returned exit code') }
        return specific ?: picked[-1]
    } catch (Throwable ignored) {
        return ''
    }
}
