// 可嵌入现有流水线的检出步骤（与 goPipeline/ciPipeline 同源）。
// 不要在已有 pipeline{} 里调用 goPipeline；复杂 CI/CD 用本步骤 + goTest/goVerify。

def call(Map cfg = [:]) {
    def credentialsId = com.company.JenkinsUtils.firstText(cfg.credentialsId, env.CRED_ID, 'github-token')
    def repo = com.company.JenkinsUtils.firstText(cfg.repo, env.REPO_URL)
    def headSha = com.company.JenkinsUtils.firstText(cfg.headSha, params['HEAD_SHA'])
    def useBranch = com.company.JenkinsUtils.firstText(cfg.branch, params['BRANCH'], 'test')

    if (headSha && repo) {
        checkout([
            $class: 'GitSCM',
            branches: [[name: headSha]],
            userRemoteConfigs: [[
                url          : repo,
                credentialsId: credentialsId,
                refspec      : '+refs/heads/*:refs/remotes/origin/* +refs/pull/*/head:refs/remotes/origin/pr/*'
            ]]
        ])
    } else if (repo) {
        git url: repo, branch: useBranch, credentialsId: credentialsId
    } else {
        checkout scm
    }

    sh 'git log -1 --format="commit %h  %s"'
    env.GIT_SHA = sh(script: 'git rev-parse --short HEAD', returnStdout: true).trim()
    env.GIT_FULL = sh(script: 'git rev-parse HEAD', returnStdout: true).trim()
    env.GIT_SUBJECT = sh(script: 'git log -1 --format=%s', returnStdout: true).trim()
    env.GIT_COMMITTER = sh(script: 'git log -1 --format=%cn', returnStdout: true).trim()

    // 人名规则（钉钉卡片、构建说明都用这里的结果）：
    //   提交人 = 改代码的人；合并人 = 把它合进分支的人（只有合并时才有）。
    //   Cursor、gnillor、root、GitHub、noreply、*[bot] 是机器，不当人用；跳过后取下一个候选。
    //   邮箱对得上 Jenkins 里的人，就显示他在 Jenkins 的名字（kerr、Frank、陈飞扬…）。
    //   全是机器时，GIT_AUTHOR 写「机器提交（原名）」，卡片另有「触发人」兜底找人。
    def fmt = '%an%x1f%ae'
    def tip = splitPerson(sh(script: "git log -1 --format='${fmt}'", returnStdout: true))
    def isMerge = sh(
        script: 'git rev-parse -q --verify HEAD^2 >/dev/null && echo yes || echo no',
        returnStdout: true
    ).trim() == 'yes'
    def candidates = []
    if (isMerge) {
        candidates << splitPerson(sh(script: "git log -1 --format='${fmt}' HEAD^2", returnStdout: true))
    }
    // squash / 普通提交：正文里的 Co-authored-by（按出现顺序）
    def body = sh(script: 'git log -1 --format=%b', returnStdout: true)
    candidates.addAll(coAuthors(body))
    candidates << tip

    def code = candidates.find { !isBotPerson(it) }
    env.GIT_AUTHOR = code ? personName(code) : "机器提交（${tip.name ?: '未知'}）"
    env.GIT_AUTHOR_IS_BOT = code ? 'false' : 'true'
    env.GIT_AUTHOR_EMAIL = code?.email ?: ''
    // 合并人：提交人不是 tip 作者时，tip 作者就是合并的人（机器不算）
    def merger = ''
    if (code && !samePerson(code, tip) && !isBotPerson(tip)) {
        merger = personName(tip)
    }
    env.GIT_MERGER = merger
    // 兼容旧模板：GIT_AUTHOR = 代码作者；合并人单独字段

    def branchName = sh(script: 'git rev-parse --abbrev-ref HEAD', returnStdout: true).trim()
    if (branchName == 'HEAD') {
        branchName = useBranch
    }
    env.GIT_BRANCH_NAME = branchName
    if (cfg.updateBuildMeta != false) {
        // 不把合并人挂到 build 标题上，避免和审批人混淆；审批通过后再写审批人名
        currentBuild.displayName = "#${env.BUILD_NUMBER} ${env.GIT_SHA}"
        def who = env.GIT_MERGER ? "提交 ${env.GIT_AUTHOR} / 合并 ${env.GIT_MERGER}" : "提交 ${env.GIT_AUTHOR}"
        currentBuild.description = "${who}｜${(env.GIT_SUBJECT ?: '').take(40)}"
    }
    echo "sha=${env.GIT_SHA} author=${env.GIT_AUTHOR} merger=${env.GIT_MERGER ?: '-'} committer=${env.GIT_COMMITTER} branch=${branchName}"
}

// ——— 人名工具 ———

@NonCPS
def splitPerson(String line) {
    def parts = (line ?: '').trim().split('\u001f', 2)
    return [name: (parts.length > 0 ? parts[0] : '').trim(), email: (parts.length > 1 ? parts[1] : '').trim().toLowerCase()]
}

@NonCPS
def coAuthors(String body) {
    def out = []
    def m = ((body ?: '') =~ /(?m)^Co-authored-by:\s*([^<\n]+?)\s*(?:<([^>\n]*)>)?\s*$/)
    while (m.find()) {
        out << [name: (m.group(1) ?: '').trim(), email: (m.group(2) ?: '').trim().toLowerCase()]
    }
    return out
}

/** 机器署名：AI 工具、worker 系统账号、root、GitHub 网页合并、各种 bot。 */
@NonCPS
def isBotPerson(Map p) {
    def n = (p?.name ?: '').toLowerCase()
    def e = (p?.email ?: '').toLowerCase()
    if (!n && !e) {
        return true
    }
    if (n in ['cursor', 'cursor agent', 'gnillor', 'root', 'github', 'jenkins', 'unknown'] || n.contains('[bot]')) {
        return true
    }
    if (e.endsWith('@cursor.com') || e.endsWith('noreply.github.com') || e == 'noreply@github.com' ||
        e.endsWith('.localdomain') || e.endsWith('@local') || e.endsWith('@localhost') || e.startsWith('gnillor@')) {
        return true
    }
    return false
}

@NonCPS
def samePerson(Map a, Map b) {
    if (a?.email && b?.email) {
        return a.email == b.email
    }
    return (a?.name ?: '') == (b?.name ?: '')
}

/** 邮箱对得上 Jenkins 用户（资料里的邮箱）就用他的 Jenkins 名字，否则用 git 名字。 */
@NonCPS
def personName(Map p) {
    def e = (p?.email ?: '').toLowerCase()
    if (e) {
        try {
            for (def u : hudson.model.User.getAll()) {
                def mail = u.getProperty(hudson.tasks.Mailer.UserProperty)?.address?.toLowerCase()
                if (mail && mail == e) {
                    return u.fullName ?: u.id
                }
            }
        } catch (Throwable ignored) {
        }
    }
    return p?.name ?: e ?: '未知'
}

