// cdGitTag 触发条件、tag 命名、凭据识别、禁用身份与失败降级测试。
import org.codehaus.groovy.control.CompilerConfiguration
import org.codehaus.groovy.control.customizers.ImportCustomizer

@groovy.transform.Field int failed = 0
def check(String name, Closure c) {
    try { c(); println "PASS  ${name}" } catch (Throwable e) { println "FAIL  ${name}: ${e.message}"; failed++ }
}

def load(Map env, Map params = [:], Map extras = [:]) {
    def cc = new CompilerConfiguration()
    cc.addCompilationCustomizers(new ImportCustomizer().addImports('com.cloudbees.groovy.cps.NonCPS'))
    def build = [result: 'SUCCESS']
    def echoed = []
    def alerts = []
    def unstables = []
    def b = new Binding([
        env         : env,
        params      : params,
        currentBuild: build,
        echo        : { msg -> echoed << msg.toString() },
        unstable    : { msg -> unstables << msg.toString(); build.result = 'UNSTABLE' },
        cdNotify    : { String ev, Map args -> alerts << [ev: ev, args: args] },
    ] + extras)
    def s = new GroovyShell(cc).parse(new File('vars/cdGitTag.groovy'))
    s.setBinding(b)
    return [s: s, env: env, build: build, echoed: echoed, alerts: alerts, unstables: unstables]
}

def baseEnv = {
    [
        CD_TRACK           : 'prod',
        CD_PROD_DEPLOYED   : 'true',
        GIT_FULL           : '8ac23def0123456789abcdef0123456789abcdef',
        CD_RELEASE_NOTE    : "修复订单超时\n影响范围：下单接口",
        CD_PROD_APPROVER_ID: 'kerr-id',
        CD_PROD_APPROVER   : 'kerr',
        BUILD_NUMBER       : '126',
    ]
}

check('生产发布成功：生成 prod-<sha7> 且正文保留完整发布说明') {
    def ctx = load(baseEnv())
    def p = ctx.s.evaluate([repo: 'git@github.com:mario-moyoung/vega-server.git', credentialsId: 'git-mario', project: 'vega-server'])
    assert p.run == true
    assert p.tagName == 'prod-8ac23de'
    assert p.gitFull == '8ac23def0123456789abcdef0123456789abcdef'
    assert p.releaseNote == "修复订单超时\n影响范围：下单接口"
    assert p.credentialsId == 'git-mario'
}

check('生产已成功但备用服失败：依然打 tag') {
    def e = baseEnv()
    e.CD_BACKUP_TARGET = 'mini'
    e.CD_BACKUP_DEPLOYED = 'false'
    def ctx = load(e)
    def p = ctx.s.evaluate([repo: 'https://github.com/Ad-Quanta/activity-core.git'])
    assert p.run == true && p.tagName == 'prod-8ac23de' && p.credentialsId == 'github-token'
}

check('测试发布：不打') {
    def e = baseEnv()
    e.CD_TRACK = 'test'
    def p = load(e).s.evaluate([repo: 'https://github.com/Ad-Quanta/activity-core.git'])
    assert p.run == false && p.reason == 'track=test'
}

check('DRY_RUN：不打') {
    def e = baseEnv()
    e.CD_DRY_RUN = 'true'
    def p = load(e).s.evaluate([repo: 'https://github.com/Ad-Quanta/activity-core.git'])
    assert p.run == false && p.reason == 'dry_run'
}

check('BACKUP_ONLY：不打') {
    def e = baseEnv()
    e.CD_BACKUP_ONLY = 'true'
    def p = load(e).s.evaluate([repo: 'https://github.com/Ad-Quanta/activity-core.git'])
    assert p.run == false && p.reason == 'backup_only'
}

check('只构建（SKIP_DEPLOY）：不打') {
    def e = baseEnv()
    e.SKIP_DEPLOY = 'true'
    def p = load(e).s.evaluate([repo: 'https://github.com/Ad-Quanta/activity-core.git'])
    assert p.run == false && p.reason == 'skip_deploy_or_build_only'
}

check('审批拒绝 / 部署未成功（CD_PROD_DEPLOYED!=true）：不打') {
    def e = baseEnv()
    e.CD_PROD_DEPLOYED = 'false'
    def p = load(e).s.evaluate([repo: 'https://github.com/Ad-Quanta/activity-core.git'])
    assert p.run == false && p.reason == 'prod_not_deployed'
}

check('无业务仓（repo 为空）：跳过') {
    def p = load(baseEnv()).s.evaluate([repo: ''])
    assert p.run == false && p.reason == 'no_repo'
}

check('已完成过（CD_GIT_TAG_DONE=true）：幂等跳过') {
    def e = baseEnv()
    e.CD_GIT_TAG_DONE = 'true'
    def p = load(e).s.evaluate([repo: 'https://github.com/Ad-Quanta/activity-core.git'])
    assert p.run == false && p.reason == 'already_done'
}

check('空发布说明（全角空白）：不打') {
    def e = baseEnv()
    e.CD_RELEASE_NOTE = '   　 \n '
    def p = load(e).s.evaluate([repo: 'https://github.com/Ad-Quanta/activity-core.git'])
    assert p.run == false && p.reason == 'empty_release_note'
}

check('SSH / HTTPS 仓库识别') {
    def s = load(baseEnv()).s
    assert s.isSshRepo('git@github.com:mario-moyoung/vega-server.git') == true
    assert s.isSshRepo('git@codeup.aliyun.com:5f53a99c6207a1a8b17fadc3/moyoung/alnair.git') == true
    assert s.isSshRepo('ssh://mario@coding.moyoung.com:2200/mario/weather-api-golang.git') == true
    assert s.isSshRepo('https://github.com/Ad-Quanta/activity-core.git') == false
}

check('禁用机器人/系统账号身份') {
    def s = load(baseEnv()).s
    assert s.isForbiddenIdentity('root', 'a@b.com') == true
    assert s.isForbiddenIdentity('jenkins', 'a@b.com') == true
    assert s.isForbiddenIdentity('github-actions[bot]', 'a@b.com') == true
    assert s.isForbiddenIdentity('kerr', 'root@local') == true
    assert s.isForbiddenIdentity('kerr', 'kerr@moyoung.com') == false
}

check('失败降级：标黄、只告警一次、不抛异常') {
    def ctx = load(baseEnv())
    def r = ctx.s.handleFailure('prod-8ac23de', '审批人未配置邮箱', 'vega-server', 'dingtalk-webhook')
    assert r.status == 'FAILED'
    assert ctx.env.CD_GIT_TAG_DONE == 'true'
    assert ctx.env.CD_GIT_TAG_FAILED == 'true'
    assert ctx.build.result == 'UNSTABLE'
    assert ctx.unstables.size() == 1
    assert ctx.alerts.size() == 1 && ctx.alerts[0].ev == 'gitTagFailed'
    assert ctx.echoed.any { it.contains('GIT TAG FAILED prod-8ac23de') }
    // 第二次调用不重复告警
    ctx.s.handleFailure('prod-8ac23de', 'again', 'vega-server', 'dingtalk-webhook')
    assert ctx.alerts.size() == 1
}

if (failed) { System.exit(1) }
println 'ALL PASS'
