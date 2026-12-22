// 运行：java -cp groovy-all.jar groovy.ui.GroovyMain test/CdResolveTrackTest.groovy
// 用脚本绑定模拟 Jenkins 的 params，不依赖 Jenkins 环境。
def loadStep(String path, Map paramsMap) {
    def shell = new GroovyShell(new Binding([params: paramsMap]))
    def script = shell.parse(new File(path))
    return script
}

@groovy.transform.Field int failed = 0
def check(String name, Closure c) {
    try { c(); println "PASS  ${name}" } catch (Throwable e) { println "FAIL  ${name}: ${e.message}"; failed++ }
}
def resolve(Map p, Map cfg = [:]) {
    def s = loadStep('vars/cdResolveTrack.groovy', p)
    return s.call([testBranch: 'test', prodBranch: 'master'] + cfg)
}

check('ENV 缺省 + test 分支 → test 轨道（旧推断）') { def r = resolve([:], [branch: 'test']); assert r.track == 'test' && !r.fatal }
check('ENV 缺省 + master → prod 轨道（旧推断）') { def r = resolve([:], [branch: 'master']); assert r.track == 'prod' && !r.fatal }
check('ENV 空白 = 缺省') { def r = resolve([ENV: '   '], [branch: 'test']); assert r.track == 'test' && !r.fatal }
['test', '测试服', '测试环境', 'Testing', 'TEST'].each { v ->
    check("ENV=${v} → test") { def r = resolve([ENV: v, BRANCH: 'feat/x']); assert r.track == 'test' && r.branch == 'feat/x' && !r.fatal }
}
['prod', '正式服', '生产环境', '正式', 'production', 'PROD'].each { v ->
    check("ENV=${v} → prod 且锁 prodBranch") { def r = resolve([ENV: v, BRANCH: 'feat/x']); assert r.track == 'prod' && r.branch == 'master' && !r.fatal }
}
check('ENV=abc → fatal，不推断') {
    def r = resolve([ENV: 'abc', BRANCH: 'master']); assert !r.track && r.fatal == '发布环境参数错误：abc，只能选测试环境或生产环境'
}
check('ENV=测试服x → fatal') { def r = resolve([ENV: '测试服x']); assert r.fatal.contains('发布环境参数错误') }
check('生产环境 + enableProd=false → notBuilt') { def r = resolve([ENV: 'prod'], [enableProd: false]); assert r.notBuilt && r.fatal }
check('测试环境选了主分支 → fatal') { def r = resolve([ENV: 'test', BRANCH: 'master']); assert r.fatal && !r.track }
check('php 默认 main / go 默认 master（来自 stacks/*.yaml）') {
    def stackDefaults = { String st -> new org.yaml.snakeyaml.Yaml().load(new File("resources/cd/stacks/${st}.yaml").text) }
    def d = new GroovyShell(new Binding([cdConfig: [stackDefaults: stackDefaults]])).parse(new File('vars/cdDefaultProdBranch.groovy'))
    assert d.call('go') == 'master' && d.call('python') == 'master' && d.call('php') == 'main' && d.call('nextjs') == 'main' && d.call('next') == 'main'
}
if (failed) { println "${failed} 个失败"; System.exit(1) }
println 'ALL PASS'
