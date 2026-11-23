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

    // HEAD %an 在 squash/merge 时常是「点合并的人」，不等于业务改动作者，也不等于 Jenkins 审批人。
    def tipAuthor = sh(script: 'git log -1 --format=%an', returnStdout: true).trim()
    def merger = ''
    def codeAuthor = tipAuthor
    def isMerge = sh(
        script: 'git rev-parse -q --verify HEAD^2 >/dev/null && echo yes || echo no',
        returnStdout: true
    ).trim() == 'yes'
    if (isMerge) {
        merger = tipAuthor
        codeAuthor = sh(script: 'git log -1 --format=%an HEAD^2', returnStdout: true).trim() ?: tipAuthor
    } else {
        // squash / 普通提交：优先取正文里第一个 Co-authored-by
        def body = sh(script: 'git log -1 --format=%b', returnStdout: true)
        def m = (body =~ /(?m)^Co-authored-by:\s*([^<\n]+?)(?:\s*<|$)/)
        if (m.find()) {
            def co = m.group(1)?.trim()
            if (co) {
                merger = tipAuthor
                codeAuthor = co
            }
        }
    }
    env.GIT_AUTHOR = codeAuthor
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
        def who = env.GIT_MERGER ? "作者 ${env.GIT_AUTHOR} / 合并 ${env.GIT_MERGER}" : "作者 ${env.GIT_AUTHOR}"
        currentBuild.description = "${who}｜${(env.GIT_SUBJECT ?: '').take(40)}"
    }
    echo "sha=${env.GIT_SHA} author=${env.GIT_AUTHOR} merger=${env.GIT_MERGER ?: '-'} committer=${env.GIT_COMMITTER} branch=${branchName}"
}
