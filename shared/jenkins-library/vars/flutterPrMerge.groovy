// Jenkins 托管合并 PR（在 Flutter Android / iOS 流水线检出构建前调用）。
//
// 行为约定：
//   1. 查询仓库指向 targetBranch 的所有 open PR（忽略 draft）。
//   2. 0 个待合并 PR：打印提示后返回 merged=false，流水线继续构建当前 targetBranch。
//   3. >1 个待合并 PR：为防误合直接报错中止，提示先清理或关闭多余 PR。
//   4. 仅 1 个待合并 PR：
//      - track == 'prod' 且 requireApproval=false：校验触发人必须具备本任务「生产环境发布（ProdRelease）」权限（或 admin）。
//      - track == 'test' 且 requireApproval=false：校验必须由真实登录用户触发。
//      - requireApproval=true：弹人工确认框选择「合并」或「跳过合并」（prod 仍限制 submitter）。
//   5. 调用 GitHub API PUT /repos/{owner}/{repo}/pulls/{number}/merge（默认 merge 方式，带 headSha 乐观锁），
//      合并成功后等待 2 秒并返回 merge commit sha，供 goCheckout 精确检出。

def call(Map cfg = [:]) {
    def repo = (cfg.repo ?: '').toString().trim()
    def credentialsId = (cfg.credentialsId ?: 'github-token').toString().trim()
    def track = (cfg.track ?: 'test').toString().trim().toLowerCase()
    def targetBranch = (cfg.targetBranch ?: '').toString().trim()
    def rawMethod = (cfg.mergeMethod ?: 'merge').toString().trim().toLowerCase()
    def mergeMethod = (rawMethod in ['merge', 'squash', 'rebase']) ? rawMethod : 'merge'
    def requireApproval = (cfg.requireApproval == true || cfg.requireApproval?.toString() == 'true')
    def approvalHours = (cfg.approvalHours ?: 24) as int

    if (!repo || !targetBranch) {
        error("flutterPrMerge: 缺少必填参数 repo 或 targetBranch")
    }

    def slug = githubSlug(repo)
    if (!slug) {
        error("flutterPrMerge: 无法解析 GitHub 仓库地址: ${repo}")
    }

    def listed = null
    withCredentials([usernamePassword(credentialsId: credentialsId, usernameVariable: 'GH_USER', passwordVariable: 'GH_TOKEN')]) {
        listed = listOpenPrs(slug, targetBranch, (env.GH_TOKEN ?: '').toString())
    }

    if (listed?.ok != true) {
        error("查询指向 ${targetBranch} 的待合并 PR 失败（HTTP ${listed?.code ?: '?'}）：${listed?.reason ?: 'unknown'}")
    }

    def drafts = []
    def ready = []
    for (def item : (listed.prs ?: [])) {
        if (item.draft == true) {
            drafts << item
        } else {
            ready << item
        }
    }

    if (!drafts.isEmpty()) {
        def draftSummary = []
        for (def d : drafts) {
            draftSummary << "#${d.number}"
        }
        echo "已忽略 ${drafts.size()} 个 Draft PR：${draftSummary.join(', ')}"
    }

    if (ready.isEmpty()) {
        echo "未发现指向 ${targetBranch} 的待合并 PR，直接构建当前 ${targetBranch}"
        return [merged: false, sha: '', prNumber: '', prTitle: '', headLabel: '']
    }

    if (ready.size() > 1) {
        def candidateLines = []
        for (def p : ready) {
            candidateLines << "#${p.number} [${p.headLabel} → ${targetBranch}] ${p.title}"
        }
        error("发现 ${ready.size()} 个指向 ${targetBranch} 的待合并 PR，为防误合已中止：${candidateLines.join('；')}。请先处理至仅保留 1 个非 Draft PR 后重试。")
    }

    def pr = ready[0]
    def uid = starterUserId()
    def allowedStr = opsAction.prodApprovers()

    if (requireApproval) {
        def mergeAction = "合并 PR #${pr.number} 并构建"
        def skipAction = "跳过合并，直接构建当前 ${targetBranch}"
        def msg = """检测到指向 ${targetBranch} 的待合并 PR：
PR：#${pr.number} ${pr.title}
来源：${pr.headLabel} → ${targetBranch}（提交 ${(pr.headSha ?: '').take(7)}，作者 ${pr.author ?: '未知'}）
方式：${mergeMethod}

请选择「${mergeAction}」或「${skipAction}」："""

        def inputArgs = [
            message   : msg,
            ok        : '确认执行',
            parameters: [
                choice(
                    name: 'PR_MERGE_CHOICE',
                    choices: [mergeAction, skipAction],
                    description: '选择是否由 Jenkins 托管合并该 PR 后再开始构建'
                ),
            ],
        ]
        if (track == 'prod') {
            if (!allowedStr) {
                error('没有可批准生产环境发布的账号。请在任务权限里授予「生产环境发布」。')
            }
            inputArgs.submitter = allowedStr
        }

        def chosen = timeout(time: approvalHours, unit: 'HOURS') {
            input(inputArgs)
        }
        def selectedChoice = (chosen instanceof Map) ? (chosen['PR_MERGE_CHOICE'] ?: '') : chosen
        if ((selectedChoice ?: '').toString().trim() != mergeAction) {
            echo "已选择跳过合并 PR #${pr.number}，直接构建当前 ${targetBranch}"
            return [merged: false, sha: '', prNumber: '', prTitle: '', headLabel: '']
        }
    } else if (track == 'prod') {
        def allowedList = []
        for (def part : (allowedStr ?: '').split(',')) {
            def t = part?.toString()?.trim()
            if (t) {
                allowedList << t
            }
        }
        def isAllowed = false
        if (uid) {
            for (def a : allowedList) {
                if (a.equalsIgnoreCase(uid)) {
                    isAllowed = true
                    break
                }
            }
        }
        if (!isAllowed) {
            error("检测到待合并 PR #${pr.number}（${pr.headLabel} → ${targetBranch}），当前发起人（${opsAction.starterName()}）无本任务「生产环境发布（ProdRelease）」权限，拒绝自动合并到 ${targetBranch}。")
        }
    } else {
        if (!uid) {
            error('自动合并 PR 需要人工登录 Jenkins 触发。')
        }
    }

    echo "准备由 Jenkins 托管合并 PR #${pr.number}：${pr.headLabel} → ${targetBranch}（head=${(pr.headSha ?: '').take(7)}，方式=${mergeMethod}）"

    def merged = null
    withCredentials([usernamePassword(credentialsId: credentialsId, usernameVariable: 'GH_USER', passwordVariable: 'GH_TOKEN')]) {
        merged = doMergePr(slug, pr.number, targetBranch, pr.headSha, mergeMethod, (env.GH_TOKEN ?: '').toString())
    }

    if (merged?.ok != true) {
        error("合并 PR #${pr.number}（${pr.headLabel} → ${targetBranch}）失败（HTTP ${merged?.code ?: '?'}）：${merged?.reason ?: 'unknown'}")
    }

    def mergeSha = (merged.sha ?: '').toString().trim()
    echo "已通过 Jenkins 托管合并 PR #${pr.number}（${pr.headLabel} → ${targetBranch}，方式=${mergeMethod}），merge commit=${mergeSha}"

    sleep time: 2, unit: 'SECONDS'

    return [
        merged   : true,
        sha      : mergeSha,
        prNumber : pr.number,
        prTitle  : pr.title,
        headLabel: pr.headLabel,
    ]
}

@NonCPS
def starterUserId() {
    try {
        def c = currentBuild.rawBuild.getCause(hudson.model.Cause.UserIdCause)
        if (c) {
            return (c.userId ?: '').toString().trim()
        }
    } catch (Throwable ignored) {
    }
    return ''
}

@NonCPS
def githubSlug(String repo) {
    def matcher = (repo ?: '') =~ /github\.com[:\/]([^\/\s]+)\/([^\/\s]+?)(?:\.git)?$/
    if (!matcher.find()) {
        return ''
    }
    return matcher.group(1) + '/' + matcher.group(2)
}

@NonCPS
def listOpenPrs(String slug, String targetBranch, String token) {
    def encodedBase = java.net.URLEncoder.encode(targetBranch, 'UTF-8')
    def res = ghCall('GET', "/repos/${slug}/pulls?state=open&base=${encodedBase}&sort=updated&direction=desc&per_page=20", token, null)
    if (res.code != '200' || !(res.parsed instanceof List)) {
        def msg = (res.parsed instanceof Map) ? (res.parsed['message'] ?: '') : ''
        def why = (msg ?: res.body ?: res.code ?: 'unknown').toString().take(200)
        return [ok: false, code: res.code, reason: why, prs: []]
    }
    def prs = []
    for (def item : (res.parsed as List)) {
        if (!(item instanceof Map)) {
            continue
        }
        def head = (item['head'] instanceof Map) ? (item['head'] as Map) : [:]
        def base = (item['base'] instanceof Map) ? (item['base'] as Map) : [:]
        def user = (item['user'] instanceof Map) ? (item['user'] as Map) : [:]
        def baseRef = (base['ref'] ?: '').toString()
        if (baseRef != targetBranch) {
            continue
        }
        def m = new LinkedHashMap()
        m['number'] = (item['number'] ?: '').toString()
        m['title'] = (item['title'] ?: '').toString()
        m['headLabel'] = (head['label'] ?: head['ref'] ?: '').toString()
        m['headSha'] = (head['sha'] ?: '').toString()
        m['baseRef'] = baseRef
        m['author'] = (user['login'] ?: '').toString()
        m['draft'] = (item['draft'] == true)
        m['state'] = (item['state'] ?: '').toString()
        prs << m
    }
    return [ok: true, code: res.code, reason: '', prs: prs]
}

@NonCPS
def doMergePr(String slug, String prNumber, String targetBranch, String headSha, String mergeMethod, String token) {
    def checkRes = ghCall('GET', "/repos/${slug}/pulls/${prNumber}", token, null)
    if (checkRes.code != '200' || !(checkRes.parsed instanceof Map)) {
        def msg = (checkRes.parsed instanceof Map) ? (checkRes.parsed['message'] ?: '') : ''
        return [ok: false, code: checkRes.code, reason: (msg ?: checkRes.body ?: 'pr-lookup-failed').toString().take(200)]
    }
    def pr = checkRes.parsed as Map
    if (pr['merged_at']) {
        return [ok: true, sha: (pr['merge_commit_sha'] ?: '').toString()]
    }
    if ((pr['state'] ?: '').toString() != 'open') {
        return [ok: false, code: checkRes.code, reason: "PR 状态为 ${pr['state']}"]
    }
    if (pr['draft'] == true) {
        return [ok: false, code: checkRes.code, reason: 'PR 仍是 draft']
    }
    def baseRef = (pr['base'] instanceof Map) ? ((pr['base'] as Map)['ref'] ?: '').toString() : ''
    if (baseRef != targetBranch) {
        return [ok: false, code: checkRes.code, reason: "目标分支是 ${baseRef}，不是 ${targetBranch}"]
    }

    def bodyMap = [merge_method: mergeMethod]
    if (headSha) {
        bodyMap['sha'] = headSha
    }
    def res = ghCall('PUT', "/repos/${slug}/pulls/${prNumber}/merge", token, groovy.json.JsonOutput.toJson(bodyMap))
    if (res.code == '200' && res.parsed instanceof Map && res.parsed['merged'] == true) {
        return [ok: true, sha: (res.parsed['sha'] ?: '').toString()]
    }

    def againRes = ghCall('GET', "/repos/${slug}/pulls/${prNumber}", token, null)
    if (againRes.code == '200' && againRes.parsed instanceof Map && againRes.parsed['merged_at']) {
        return [ok: true, sha: (againRes.parsed['merge_commit_sha'] ?: '').toString()]
    }

    def msg = (res.parsed instanceof Map) ? (res.parsed['message'] ?: '') : ''
    def why = (msg ?: res.body ?: res.code ?: 'unknown').toString().take(200)
    if (res.code == '403') {
        why = "${why}（请确认 Jenkins 凭据 github-token 对该仓库有 Write/Merge 权限）"
    }
    return [ok: false, code: res.code, reason: why]
}

@NonCPS
def gateProxy() {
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
        conn.setRequestProperty('User-Agent', 'jenkins-flutter-cd')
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
                parsed = new groovy.json.JsonSlurperClassic().parseText(body)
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
