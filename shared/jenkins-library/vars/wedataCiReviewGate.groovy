import groovy.json.JsonSlurperClassic

def reviewJsonMap(String text) { new JsonSlurperClassic().parseText(text ?: '{}') }
def reviewJsonField(String text, String field) {
    def parsed = new JsonSlurperClassic().parseText(text ?: '{}')
    def value = parsed[field]
    return value == null ? '' : value.toString()
}

@NonCPS
def gitCredentialKind(String credentialId) {
    if (!credentialId) {
        return 'missing'
    }
    def item = null
    try {
        item = currentBuild?.rawBuild?.parent
    } catch (Throwable ignored) {
        item = null
    }
    def jenkinsInst = jenkins.model.Jenkins.get()
    def loader = jenkinsInst.getPluginManager().uberClassLoader
    def providerCls = loader.loadClass('com.cloudbees.plugins.credentials.CredentialsProvider')
    def stdCredCls = loader.loadClass('com.cloudbees.plugins.credentials.common.StandardCredentials')
    def userPassCls = loader.loadClass('com.cloudbees.plugins.credentials.common.StandardUsernamePasswordCredentials')
    def target = item ?: jenkinsInst
    def creds = providerCls.lookupCredentials(stdCredCls, target, hudson.security.ACL.SYSTEM, [])
    def cred = creds.find { it.id == credentialId }
    if (cred == null) {
        return 'missing'
    }
    if (userPassCls.isInstance(cred)) {
        return 'password'
    }
    return cred.getClass().getSimpleName()
}

def failWithReason(String msg) {
    env.CD_FAIL_REASON = msg
    error(msg)
}

def waitForService(String url, int maxAttempts = 12, int intervalSec = 15) {
    def waited = false
    for (int attempt = 1; attempt <= maxAttempts; attempt++) {
        def rc = sh(returnStatus: true, script: 'curl -fsS --max-time 5 "$WEDATA_CI_URL/healthz" >/dev/null 2>&1')
        if (rc == 0) {
            if (waited) {
                echo "[AI 评审] 服务已恢复，继续提交评审：${url}"
            }
            return
        }
        waited = true
        if (attempt < maxAttempts) {
            echo "[AI 评审] 服务暂不可用（可能正在重启），等待 ${intervalSec} 秒后重试（${attempt}/${maxAttempts}）：${url}"
            sleep intervalSec
        }
    }
    def totalSec = (maxAttempts - 1) * intervalSec
    failWithReason("[AI 评审] 服务持续不可用（已重试 ${maxAttempts} 次、等待约 ${totalSec} 秒），可能正在重启或维护，请稍后重新发布。地址：${url}")
}

def submitReviewWithRetry(String url, int maxAttempts = 6, int intervalSec = 15) {
    for (int attempt = 1; attempt <= maxAttempts; attempt++) {
        def httpCode = sh(
            returnStdout: true,
            script: 'curl -sS --max-time 30 -o wedata-ci-review-response.json -w "%{http_code}" -X POST -H "Authorization: Bearer $WEDATA_CI_TOKEN" -H "Content-Type: application/json" --data-binary @wedata-ci-review.json "$WEDATA_CI_URL/api/v1/jenkins/reviews" || true'
        ).trim()
        if (httpCode ==~ /2[0-9][0-9]/) {
            return
        }
        def transientErr = (!httpCode || httpCode == '000' || httpCode in ['502', '503', '504'])
        if (!transientErr) {
            def body = fileExists('wedata-ci-review-response.json') ? readFile('wedata-ci-review-response.json').take(500) : ''
            failWithReason("[AI 评审] 提交评审失败（HTTP ${httpCode}）：${body}")
        }
        if (attempt < maxAttempts) {
            echo "[AI 评审] 提交评审暂失败（可能正在重启，状态=${httpCode ?: '连接失败'}），等待 ${intervalSec} 秒后重试（${attempt}/${maxAttempts}）"
            sleep intervalSec
        } else {
            failWithReason("[AI 评审] 提交评审持续失败（状态=${httpCode ?: '连接失败'}，已重试 ${maxAttempts} 次），服务可能仍在重启或维护，请稍后重新发布。地址：${url}")
        }
    }
}

def fetchReviewStatus(String reviewId) {
    def httpCode = sh(
        returnStdout: true,
        script: 'curl -sS --max-time 30 -o wedata-ci-review-status.json -w "%{http_code}" -H "Authorization: Bearer $WEDATA_CI_TOKEN" "$WEDATA_CI_URL/api/v1/jenkins/reviews/' + reviewId + '" || true'
    ).trim()
    if (httpCode ==~ /2[0-9][0-9]/) {
        return true
    }
    if (!httpCode || httpCode == '000' || httpCode in ['502', '503', '504']) {
        echo "[AI 评审] 查询评审结果暂失败（可能正在重启，状态=${httpCode ?: '连接失败'}），15 秒后继续重试..."
        sleep 15
        return false
    }
    def body = fileExists('wedata-ci-review-status.json') ? readFile('wedata-ci-review-status.json').take(500) : ''
    failWithReason("[AI 评审] 查询评审结果失败（HTTP ${httpCode}，单号=${reviewId}）：${body}")
}

def call(Map args = [:]) {
    env.CD_FAIL_REASON = ''
    def url = (args.wedataCiUrl ?: env.WEDATA_CI_URL ?: '').toString().trim()
    def credentialId = (args.wedataCiCredentialId ?: env.WEDATA_CI_CREDENTIAL_ID ?: '').toString().trim()
    def keyId = (args.wedataCiGitKeyId ?: env.WEDATA_CI_GIT_KEY_ID ?: '').toString().trim()
    def gitCredId = (args.gitCredentialId ?: 'github-token').toString().trim()
    def gitCredKind = gitCredentialKind(gitCredId)
    def useSshKey = (gitCredKind == 'BasicSSHUserPrivateKey')
    def repoStr = (args.repositoryUrl ?: '').toString()
    def isSupportedHost = repoStr.contains('github.com') || repoStr.contains('codeup.aliyun.com') || repoStr.contains('coding.moyoung.com')
    if (!url && isSupportedHost) { url = 'http://10.0.30.155:56727' }
    if (!credentialId && isSupportedHost) { credentialId = 'wedata-ci-review-token' }
    if (!keyId && isSupportedHost) { keyId = useSshKey ? gitCredId : 'jenkins-http' }
    if (!url || !credentialId || !keyId) {
        echo 'wedata-ci review gate is not configured for this project'
        return
    }
    def creds = [string(credentialsId: credentialId, variable: 'WEDATA_CI_TOKEN')]
    if (!useSshKey) {
        creds << usernamePassword(credentialsId: gitCredId, usernameVariable: 'WEDATA_GIT_USER', passwordVariable: 'WEDATA_GIT_TOKEN')
    }
    withCredentials(creds) {
        withEnv(["WEDATA_CI_URL=${url}"]) {
            def payloadMap = [
                repository_url: args.repositoryUrl,
                git_key_id    : keyId,
                commit        : args.commit,
                base_commit   : args.baseCommit,
                environment   : args.environment,
                build_id      : env.BUILD_TAG,
                build_url     : env.BUILD_URL,
            ]
            if (!useSshKey) {
                payloadMap.git_username = env.WEDATA_GIT_USER
                payloadMap.git_token = env.WEDATA_GIT_TOKEN
            }
            def payload = groovy.json.JsonOutput.toJson(payloadMap)
            writeFile file: 'wedata-ci-review.json', text: payload
            waitForService(url)
            submitReviewWithRetry(url)
            def reviewId = reviewJsonField(readFile('wedata-ci-review-response.json'), 'review_id')
            if (!(reviewId ==~ /[A-Za-z0-9_]+/)) {
                failWithReason("[AI 评审] 返回的评审单号无效")
            }
            echo "wedata-ci review started ${reviewId} (git_key_id=${keyId})"
            timeout(time: 30, unit: 'MINUTES') {
                waitUntil {
                    if (!fetchReviewStatus(reviewId)) {
                        return false
                    }
                    def statusText = readFile('wedata-ci-review-status.json')
                    def report = reviewJsonMap(statusText)
                    def state = report.status?.toString() ?: ''
                    def verdict = report.verdict?.toString() ?: ''
                    def summary = (report.summary?.toString() ?: '').replace('\n', ' ')
                    def counts = report.finding_counts instanceof Map ? report.finding_counts : [:]
                    def p0 = (counts.P0 ?: 0) as int; def p1 = (counts.P1 ?: 0) as int; def p2 = (counts.P2 ?: 0) as int
                    def reviewSummary = "wedata-ci review=${reviewId} verdict=${verdict ?: state} P0=${p0} P1=${p1} P2=${p2} ${summary}"
                    echo reviewSummary
                    currentBuild.description = ((currentBuild.description ?: '') + " | " + reviewSummary).take(1000)
                    (report.comments ?: []).each { c -> echo "[${c.priority}] ${c.path ?: ''}:${c.start_line ?: ''} ${c.title ?: ''} ${c.body ?: ''}" }
                    if (state == 'completed' && verdict == 'clean') { env.CD_FAIL_REASON = ''; echo "wedata-ci review clean ${reviewId}"; return true }
                    if (state == 'completed' && verdict == 'findings' && p0 == 0 && p1 == 0) { env.CD_FAIL_REASON = ''; echo "wedata-ci review passed with P2 findings ${reviewId}"; return true }
                    if (state == 'completed' && (p0 > 0 || p1 > 0)) {
                        archiveArtifacts artifacts: 'wedata-ci-review-status.json', allowEmptyArchive: false, onlyIfSuccessful: false
                        def allComments = (report.comments ?: [])
                        def preview = allComments.take(3).collect { c ->
                            def relPath = (c.path ?: '(unknown file)').toString().replaceFirst('^/tmp/wedata-ci-review-[^/]+/source/', '')
                            def title = (c.title ?: '').toString().replace('\n', ' ').trim().take(60)
                            "[${c.priority ?: 'P?'}] ${relPath}:${c.start_line ?: 0} ${title}".trim()
                        }
                        if (allComments.size() > 3) {
                            preview << "… 其余 ${allComments.size() - 3} 条见评审详情"
                        }
                        def details = preview ? "\n" + preview.join("\n") : ""
                        def reviewUrl = "${env.BUILD_URL}artifact/wedata-ci-review-status.json"
                        def message = "AI 评审发现 P0=${p0} P1=${p1} P2=${p2}${details}\n详情：${reviewUrl}"
                        input message: message, ok: 'Approve release'
                        return true
                    }
                    if (['failed', 'cancelled', 'expired'].contains(state) || (state == 'completed' && verdict != 'clean')) { failWithReason("wedata-ci review blocked release: ${summary ?: state}") }
                    sleep 10
                    return false
                }
            }
        }
    }
}
