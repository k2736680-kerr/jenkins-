// GitHub -> Jenkins。NPS 只转发 /github-webhook/，所以逻辑挂在这个地址上。
// test：必须向 test 提 PR。auto-ci 对当前 head 给出 No findings 后自动 squash 合并，
//       这次合并产生的 push 才构建并自动部署。直接推 test 不构建。
// master：向 master 提 PR。auto-ci 给出 No findings 后只触发「验 PR 代码」，不合并；
//       开发在 Jenkins 点「发布到测试服」时才由流水线合并并复验，再自动测发。
//       push master 仍触发完整 CD（先自动测发，正式前点一次）。
// pull_request 本身不构建。
import jakarta.servlet.Filter
import jakarta.servlet.FilterChain
import jakarta.servlet.FilterConfig
import jakarta.servlet.ServletRequest
import jakarta.servlet.ServletResponse
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import hudson.model.BooleanParameterValue
import hudson.model.Cause
import hudson.model.CauseAction
import hudson.model.ParametersAction
import hudson.model.StringParameterValue
import hudson.security.ACL
import hudson.util.PluginServletFilter
import jenkins.model.Jenkins
import com.cloudbees.plugins.credentials.CredentialsProvider
import com.cloudbees.plugins.credentials.common.StandardUsernamePasswordCredentials
import org.jenkinsci.plugins.plaincredentials.StringCredentials

class MartechGithubHookFilter implements Filter {
    private static final String REPO = 'Ad-Quanta/martechmng-be'
    private static final String JOB = 'ad-products/martechmng-be-ci'
    private static final String LOG = '/var/jenkins_home/martech-github-hook.log'
    private static final String AI_BOT = 'adquanta-auto-ci[bot]'
    private static final String STATUS_CONTEXT = 'jenkins/test-gate'

    void init(FilterConfig cfg) {}

    void destroy() {}

    void doFilter(ServletRequest request, ServletResponse response, FilterChain chain) {
        def http = request as HttpServletRequest
        def uri = http.requestURI ?: ''
        def hit = uri == '/github-webhook' || uri == '/github-webhook/' ||
            uri.endsWith('/github-webhook') || uri.endsWith('/github-webhook/')
        if (!hit) {
            chain.doFilter(request, response)
            return
        }
        def out = response as HttpServletResponse
        if (http.method == 'GET') {
            out.status = 200
            out.contentType = 'text/plain; charset=utf-8'
            out.writer.write('hook')
            out.writer.flush()
            return
        }
        if (http.method != 'POST') {
            chain.doFilter(request, response)
            return
        }
        byte[] body = http.inputStream.bytes
        def secret = webhookSecret()
        if (!secret) {
            note('event=- result=secret-missing')
            out.status = 401
            out.contentType = 'text/plain; charset=utf-8'
            out.writer.write('unauthorized')
            return
        }
        def actual = http.getHeader('X-Hub-Signature-256') ?: ''
        if (!signatureOk(secret, body, actual)) {
            note('event=' + (http.getHeader('X-GitHub-Event') ?: '-') + ' result=bad-signature')
            out.status = 401
            out.contentType = 'text/plain; charset=utf-8'
            out.writer.write('unauthorized')
            return
        }
        def event = http.getHeader('X-GitHub-Event') ?: ''
        def result = 'ignored'
        try {
            def payload = body.length == 0 ? [:] : new JsonSlurper().parse(body)
            result = handle(event, payload)
        } catch (Throwable t) {
            result = 'error'
            def reason = "${t.class.name}: ${t.message}"
            println "martech-github-hook error: ${reason}"
            note("event=${event} result=error detail=${reason}")
        }
        note("event=${event} result=${result}")
        out.status = 200
        out.contentType = 'text/plain; charset=utf-8'
        out.writer.write(result)
        out.writer.flush()
    }

    private String handle(String event, def payload) {
        def repo = payload?.repository?.full_name
        if (repo == 'mario-moyoung/vega-api') {
            return handleVega(event, payload)
        }
        if (repo != REPO) {
            return 'ignored-repo'
        }
        if (event == 'ping') {
            return 'pong'
        }
        if (event == 'push') {
            def ref = payload.ref ?: ''
            def deleted = payload.deleted == true || payload.after == ('0' * 40)
            if (deleted) {
                return 'ignored'
            }
            if (ref == 'refs/heads/test') {
                return handleTestPush(payload)
            }
            if (ref == 'refs/heads/master' || ref == 'refs/heads/main') {
                def branch = ref.endsWith('/main') ? 'main' : 'master'
                return queue(branch, '', '', false, "GitHub push ${ref}")
            }
            return 'ignored'
        }
        if (event == 'pull_request_review') {
            return handleReviewSubmitted(payload)
        }
        if (event == 'pull_request') {
            // 打开或更新 PR 不构建。等 auto-ci 对当前 head 给出 No findings 再触发。
            return 'ignored-pr'
        }
        return 'ignored'
    }

    /** 按 PR 的目标分支分流：test 自动合并，master 只触发验证。 */
    private String handleReviewSubmitted(def payload) {
        def base = (payload?.pull_request?.base?.ref ?: '').toString()
        if (base == 'test') {
            return handleTestReview(payload)
        }
        if (base == 'master' || base == 'main') {
            return handleProdReview(payload, base)
        }
        return 'ignored-base'
    }

    /**
     * master 的 PR：AI 通过后只排队「验证 PR 代码」，不合并。
     * 是否合并由开发在 Jenkins 点「发布到测试服」决定，流水线里做，见 goCdPipeline.mergePrAndVerify。
     */
    private String handleProdReview(def payload, String base) {
        if ((payload?.action ?: '') != 'submitted') {
            return 'ignored'
        }
        def pr = payload?.pull_request
        def reviewer = (payload?.review?.user?.login ?: '').toString()
        if (reviewer != AI_BOT) {
            return 'ignored-reviewer'
        }
        def number = pr?.number?.toString()
        if (!number) {
            return 'ignored'
        }
        def fresh = ghObject("/repos/${REPO}/pulls/${number}")
        if (fresh == null) {
            return 'ai-lookup-failed'
        }
        if (fresh.draft == true) {
            return 'ignored-draft'
        }
        if (fresh.merged_at) {
            return 'ignored-already-merged'
        }
        if ((fresh.state ?: '') != 'open') {
            return 'ignored-closed'
        }
        def head = (fresh?.head?.sha ?: '').toString()
        def verdict = reviewVerdict(number, head)
        if (verdict != 'clean') {
            return "ai-${verdict}"
        }
        markStatus(head, 'pending', 'AI 已通过，等待 Jenkins 验证 PR 代码')
        return queue('master', '', head, false, "GitHub ${base} PR #${number} AI clean, verify only", number, base)
    }

    /** 直接推 test 不构建。只有「合入 test 的 PR，且该 PR head 的最新 AI 结论是 No findings」才排队。 */
    private String handleTestPush(def payload) {
        def sha = (payload?.after ?: '').toString()
        if (!sha || sha == ('0' * 40)) {
            return 'ignored'
        }
        def sender = (payload?.sender?.login ?: payload?.pusher?.name ?: '').toString()
        if (sender.contains('github-actions')) {
            return 'ignored-bot'
        }
        def pulls = null
        def pr = null
        for (int attempt = 0; attempt < 3; attempt++) {
            pulls = ghList("/repos/${REPO}/commits/${sha}/pulls")
            pr = pulls == null ? null : testMergePr(pulls, sha)
            if (pulls != null && pr != null) {
                break
            }
            if (attempt < 2) {
                sleep(2000)
            }
        }
        if (pulls == null) {
            return 'ai-lookup-failed'
        }
        if (pr == null) {
            markStatus(sha, 'failure', '直接推 test 不构建。请向 test 提 PR，等 AI 无问题后会自动合并')
            return 'ignored-direct-test'
        }
        def verdict = reviewVerdict(pr.number as String, (pr?.head?.sha ?: '').toString())
        if (verdict != 'clean') {
            markStatus(sha, 'failure', "AI 审核未通过（${verdict}），test 不构建")
            return "ai-${verdict}"
        }
        markStatus(sha, 'pending', 'AI 已通过，开始构建并自动部署测试服')
        return queue('test', '', sha, false, "GitHub test PR #${pr.number} AI clean")
    }

    /**
     * auto-ci 提交 review 后：只看当前 head 的最新结论。
     * No findings 且 PR 仍打开 → squash 合并（自动审批）。随后的 push 再构建。
     * 人已经合并、当时 push 被拦住 → 这里补一次构建。
     */
    private String handleTestReview(def payload) {
        if ((payload?.action ?: '') != 'submitted') {
            return 'ignored'
        }
        def pr = payload?.pull_request
        if ((pr?.base?.ref ?: '') != 'test') {
            return 'ignored-base'
        }
        def reviewer = (payload?.review?.user?.login ?: '').toString()
        if (reviewer != AI_BOT) {
            return 'ignored-reviewer'
        }
        def number = pr?.number?.toString()
        if (!number) {
            return 'ignored'
        }
        def fresh = ghObject("/repos/${REPO}/pulls/${number}")
        if (fresh == null) {
            return 'ai-lookup-failed'
        }
        if (fresh.draft == true) {
            return 'ignored-draft'
        }
        def head = (fresh?.head?.sha ?: '').toString()
        def verdict = reviewVerdict(number, head)
        if (verdict != 'clean') {
            return "ai-${verdict}"
        }
        if (fresh.merged_at) {
            def mergeSha = (fresh.merge_commit_sha ?: '').toString()
            if (!mergeSha) {
                return 'ai-no-merge-sha'
            }
            markStatus(mergeSha, 'pending', 'AI 已通过，开始构建并自动部署测试服')
            return queue('test', '', mergeSha, false, "GitHub test PR #${number} AI clean after merge")
        }
        if ((fresh.state ?: '') != 'open') {
            return 'ignored-closed'
        }
        def merged = gh('PUT', "/repos/${REPO}/pulls/${number}/merge", JsonOutput.toJson([merge_method: 'squash']))
        if (merged.code == '200' && merged.parsed?.merged == true) {
            return "auto-merged-${number}"
        }
        def again = ghObject("/repos/${REPO}/pulls/${number}")
        if (again?.merged_at) {
            return "auto-merged-${number}"
        }
        def why = (merged.parsed?.message ?: merged.body ?: merged.code ?: '').toString().take(180)
        note("merge-failed pr=${number} ${why}")
        return 'merge-failed'
    }

    private String reviewVerdict(String number, String headSha) {
        if (!headSha) {
            return 'no-review'
        }
        def reviews = ghList("/repos/${REPO}/pulls/${number}/reviews?per_page=100")
        if (reviews == null) {
            return 'lookup-failed'
        }
        def latest = latestAiReview(reviews, headSha)
        if (latest == null) {
            return 'no-review'
        }
        return aiVerdict(latest.body?.toString())
    }

    private Map testMergePr(List pulls, String sha) {
        Map found = null
        pulls.each { p ->
            if (found != null) {
                return
            }
            def base = (p?.base?.ref ?: '').toString()
            def mergeSha = (p?.merge_commit_sha ?: '').toString()
            if (base == 'test' && p?.merged_at && mergeSha == sha) {
                found = p as Map
            }
        }
        return found
    }

    private Map latestAiReview(List reviews, String headSha) {
        Map best = null
        reviews.each { r ->
            if ((r?.user?.login ?: '').toString() != AI_BOT) {
                return
            }
            if ((r?.commit_id ?: '').toString() != headSha) {
                return
            }
            def at = (r?.submitted_at ?: '').toString()
            if (best == null || at > (best.submitted_at ?: '').toString()) {
                best = r as Map
            }
        }
        return best
    }

    /** 只认 Codex Review 标题下第一行。No findings. 才算通过，出现 Found 一律拦住。 */
    private String aiVerdict(String body) {
        def text = (body ?: '').replaceAll(/(?s)<!--.*?-->/, '')
        def matcher = (text =~ /(?m)^##[ \t]*Codex Review[ \t]*\r?\n+[ \t]*(No findings\.|Found[ \t].*)$/)
        if (!matcher.find()) {
            return 'unknown'
        }
        def line = matcher.group(1).trim()
        return line == 'No findings.' ? 'clean' : 'issues'
    }

    private void markStatus(String sha, String state, String description) {
        try {
            def body = JsonOutput.toJson([
                state      : state,
                context    : STATUS_CONTEXT,
                description: description.take(140)
            ])
            gh('POST', "/repos/${REPO}/statuses/${sha}", body)
        } catch (Throwable t) {
            note("status-failed ${t.class.simpleName}")
        }
    }

    private List ghList(String path) {
        def res = gh('GET', path, null)
        return (res.code == '200' && res.parsed instanceof List) ? (res.parsed as List) : null
    }

    private Map ghObject(String path) {
        def res = gh('GET', path, null)
        return (res.code == '200' && res.parsed instanceof Map) ? (res.parsed as Map) : null
    }

    private Map gh(String method, String path, String jsonBody) {
        def token = githubToken()
        if (!token) {
            return [code: '0', parsed: null, body: 'no-token']
        }
        HttpURLConnection conn = null
        try {
            def url = new URL('https://api.github.com' + path)
            conn = (HttpURLConnection) url.openConnection(githubProxy())
            conn.setRequestMethod(method)
            conn.setConnectTimeout(20000)
            conn.setReadTimeout(40000)
            conn.setInstanceFollowRedirects(false)
            conn.setRequestProperty('Authorization', 'token ' + token)
            conn.setRequestProperty('Accept', 'application/vnd.github+json')
            conn.setRequestProperty('X-GitHub-Api-Version', '2022-11-28')
            conn.setRequestProperty('User-Agent', 'jenkins-martech-hook')
            if (jsonBody != null) {
                conn.doOutput = true
                conn.setRequestProperty('Content-Type', 'application/json; charset=utf-8')
                conn.outputStream.withWriter('UTF-8') { it.write(jsonBody) }
            }
            def code = conn.responseCode.toString()
            def stream = (code.startsWith('2') ? conn.inputStream : conn.errorStream)
            def body = stream == null ? '' : stream.getText('UTF-8')
            def parsed = null
            try {
                if (body) {
                    parsed = new JsonSlurper().parseText(body)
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

    private Proxy githubProxy() {
        // 没配 HTTPS_PROXY/HTTP_PROXY 就直连，不再兜底 155:17887（代理已去掉）。
        def raw = (System.getenv('HTTPS_PROXY') ?: System.getenv('https_proxy') ?: System.getenv('HTTP_PROXY') ?: '').toString().trim()
        if (!raw) {
            return Proxy.NO_PROXY
        }
        def matcher = (raw =~ /https?:\/\/([^:\/]+):(\d+)/)
        if (!matcher.find()) {
            return Proxy.NO_PROXY
        }
        return new Proxy(Proxy.Type.HTTP, new InetSocketAddress(matcher.group(1), matcher.group(2) as int))
    }

    private String githubToken() {
        def creds = CredentialsProvider.lookupCredentials(
            StandardUsernamePasswordCredentials.class,
            Jenkins.get(),
            ACL.SYSTEM,
            java.util.Collections.emptyList()
        )
        def found = creds.find { it.id == 'github-token' }
        return found?.password?.plainText
    }

    /** vega-api 没有审核机器人。push 到 test 或 main 直接构建，不合并。 */
    private String handleVega(String event, def payload) {
        if (event == 'ping') {
            return 'pong'
        }
        if (event != 'push') {
            return 'ignored'
        }
        def ref = (payload?.ref ?: '').toString()
        def deleted = payload?.deleted == true || (payload?.after ?: '') == ('0' * 40)
        if (deleted) {
            return 'ignored'
        }
        if (ref != 'refs/heads/test' && ref != 'refs/heads/main') {
            return 'ignored'
        }
        def branch = ref.endsWith('/main') ? 'main' : 'test'
        def sha = (payload?.after ?: '').toString()
        return queueJob('moyoung-service/vega-api', branch, sha, "GitHub push ${ref}")
    }

    private String queueJob(String jobName, String branch, String headSha, String noteText) {
        def ctx = ACL.as2(ACL.SYSTEM2)
        try {
            def job = Jenkins.get().getItemByFullName(jobName)
            if (job == null || !job.isBuildable()) {
                return 'job-unavailable'
            }
            def params = new ParametersAction([
                new StringParameterValue('BRANCH', branch),
                new StringParameterValue('HEAD_SHA', headSha ?: ''),
                new BooleanParameterValue('VERIFY_ONLY', false),
                new BooleanParameterValue('BUILD_ONLY', false),
            ])
            def cause = new CauseAction(new Cause.RemoteCause('jenkins-hook.test.moyoung.com', noteText))
            def future = job.scheduleBuild2(0, params, cause)
            return future == null ? 'not-queued' : 'queued'
        } finally {
            ctx.close()
        }
    }

    private String queue(String branch, String baseSha, String headSha, boolean verifyOnly, String noteText) {
        return queue(branch, baseSha, headSha, verifyOnly, noteText, '', '')
    }

    /** prNumber 非空时走 PR 模式：验证 PR 代码，合并与否由 Jenkins 里的审批决定。 */
    private String queue(String branch, String baseSha, String headSha, boolean verifyOnly,
                         String noteText, String prNumber, String prBase) {
        // GitHub 调用是匿名的。拿任务和入队要换成系统身份，不然项目矩阵权限会挡住。
        def ctx = ACL.as2(ACL.SYSTEM2)
        try {
            def job = Jenkins.get().getItemByFullName(JOB)
            if (job == null || !job.isBuildable()) {
                return 'job-unavailable'
            }
            def params = new ParametersAction([
                new StringParameterValue('BRANCH', branch),
                new StringParameterValue('BASE_SHA', baseSha),
                new StringParameterValue('HEAD_SHA', headSha),
                new BooleanParameterValue('VERIFY_ONLY', verifyOnly),
                new StringParameterValue('PR_NUMBER', prNumber ?: ''),
                new StringParameterValue('PR_BASE', prBase ?: ''),
                new BooleanParameterValue('FLOW_TEST', false)
            ])
            def cause = new CauseAction(new Cause.RemoteCause('jenkins-hook.test.moyoung.com', noteText))
            def future = job.scheduleBuild2(0, params, cause)
            return future == null ? 'not-queued' : 'queued'
        } finally {
            ctx.close()
        }
    }

    private String webhookSecret() {
        def creds = CredentialsProvider.lookupCredentials(
            StringCredentials.class,
            Jenkins.get(),
            ACL.SYSTEM,
            java.util.Collections.emptyList()
        )
        def found = creds.find { it.id == 'github-webhook-secret' }
        return found?.secret?.plainText
    }

    private boolean signatureOk(String secret, byte[] body, String actual) {
        def mac = Mac.getInstance('HmacSHA256')
        mac.init(new SecretKeySpec(secret.getBytes('UTF-8'), 'HmacSHA256'))
        def digest = mac.doFinal(body)
        def sb = new StringBuilder('sha256=')
        for (int i = 0; i < digest.length; i++) {
            sb.append(String.format('%02x', digest[i] & 0xff))
        }
        return MessageDigest.isEqual(sb.toString().getBytes('UTF-8'), actual.getBytes('UTF-8'))
    }

    private void note(String line) {
        def text = new Date().format("yyyy-MM-dd'T'HH:mm:ss'Z'", TimeZone.getTimeZone('UTC')) + ' ' + line
        println "martech-github-hook ${text}"
        try {
            def file = new File(LOG)
            if (!file.exists() || file.length() < 1024 * 1024) {
                file.append(text + '\n')
            }
        } catch (Throwable ignored) {
        }
    }
}

def ctx = Jenkins.get().servletContext
def prev = ctx.getAttribute('martechGithubHookFilter')
if (prev != null) {
    try {
        PluginServletFilter.removeFilter(prev)
    } catch (Throwable t) {
        println "filter_remove=${t.class.simpleName}"
    }
}
def filter = new MartechGithubHookFilter()
PluginServletFilter.addFilter(filter)
ctx.setAttribute('martechGithubHookFilter', filter)
println 'filter_installed=true'
