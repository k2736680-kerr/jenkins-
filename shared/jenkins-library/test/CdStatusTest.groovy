// cdStatus 文案与描述改写。用 Binding 模拟 env / currentBuild / prodApprovalGate。
@groovy.transform.Field int failed = 0
def check(String name, Closure c) { try { c(); println "PASS  ${name}" } catch (Throwable e) { println "FAIL  ${name}: ${e.message}"; failed++ } }
def run(Map env, String kind, boolean terminal = true) {
    def build = [description: '', displayName: '', startTimeInMillis: System.currentTimeMillis() - 65000]
    env.BUILD_NUMBER = env.BUILD_NUMBER ?: '125'
    def gate = [noteSummary: { int n -> (env.CD_RELEASE_NOTE ?: '') }]
    def s = new GroovyShell(new Binding([env: env, currentBuild: build, prodApprovalGate: gate])).parse(new File('vars/cdStatus.groovy'))
    def text = terminal ? s.finish(kind) : s.update(kind)
    return [text: text, desc: build.description, name: build.displayName, env: env]
}
check('审批超时：描述重写，没有待审批') {
    def r = run([CD_TRACK: 'prod', CD_BRANCH: 'main', GIT_SHA: '8ac23def0', CD_PROD_APPROVAL_STATUS: 'TIMEOUT', CD_RELEASE_NOTE: 'fix x'], 'aborted')
    assert r.text == '审批超时' && r.desc.contains('结果 审批超时') && !r.desc.contains('待审批')
    assert r.name == '#125 生产发布 · 8ac23de'
    assert r.desc.contains('发布环境 生产环境') && r.desc.contains('分支 main') && r.desc.contains('Commit 8ac23de') && r.desc.contains('发布说明 fix x')
}
check('审批拒绝') { assert run([CD_PROD_APPROVAL_STATUS: 'REJECTED'], 'aborted').text == '审批拒绝' }
check('人工取消（无审批结果）') { assert run([:], 'aborted').text == '人工取消' }
check('测试发布标题') { assert run([CD_TRACK: 'test', GIT_SHA: 'abcdef123'], 'success').name == '#125 测试发布 · abcdef1' }
check('发布失败') { assert run([:], 'failure').text == '发布失败' }
check('发布成功') { assert run([:], 'success').text == '发布成功' }
check('备用服失败 → 部分成功') {
    assert run([CD_BACKUP_TARGET: 'mini', CD_PROD_TARGET: '5'], 'unstable').text == '部分成功（备用服失败）'
}
check('git tag 失败 → 生产已发布，git tag 失败') {
    assert run([CD_TRACK: 'prod', CD_GIT_TAG_FAILED: 'true'], 'unstable').text == '生产已发布，git tag 失败'
}
check('备用服失败 + git tag 失败') {
    assert run([CD_BACKUP_TARGET: 'mini', CD_PROD_TARGET: '5', CD_GIT_TAG_FAILED: 'true'], 'unstable').text == '部分成功（备用服失败、git tag 失败）'
}
check('只发备用服失败：不出现主服已发布，标题为备用服发布') {
    def r = run([CD_BACKUP_ONLY: 'true', CD_BACKUP_TARGET: 'mini', CD_TRACK: 'prod', GIT_SHA: 'abc1234'], 'unstable')
    assert r.text == '仅备用服：失败，待补发' && !r.desc.contains('主服') && r.name.contains('备用服发布')
}
check('中间状态 + 审批等待耗时 + 构建耗时') {
    def r = run([CD_TRACK: 'prod', CD_APPROVAL_WAIT_SEC: '125'], '待审批', false)
    assert r.desc.contains('结果 待审批') && r.desc.contains('审批等待 2分5秒') && r.desc.contains('构建耗时 1分')
}
if (failed) { System.exit(1) }
println 'ALL PASS'
