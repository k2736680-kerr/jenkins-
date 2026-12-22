// cdParams / flutterParams：所有栈的发布页参数一致；Flutter 没有备用服。
@groovy.transform.Field int failed = 0
def check(String name, Closure c) { try { c(); println "PASS  ${name}" } catch (Throwable e) { println "FAIL  ${name}: ${e.message}"; failed++ } }

class P { String type; Map a; static P of(String t, Map a) { new P(type: t, a: a) } }
def binding = new Binding([
    choice      : { Map m -> P.of('choice', m) },
    string      : { Map m -> P.of('string', m) },
    text        : { Map m -> P.of('text', m) },
    booleanParam: { Map m -> P.of('bool', m) },
])
def load = { String f -> new GroovyShell(binding).parse(new File("vars/${f}.groovy")) }
binding.setVariable('cdDefaultProdBranch', [call: { Object s -> ['go', 'python'].contains(s) ? 'master' : (s == 'flutter' ? 'master' : 'main') }])
def cdParams = load('cdParams')
binding.setVariable('cdParams', [call: { Map c -> cdParams.call(c) }])
def flutterParams = load('flutterParams')
def names = { List l -> l.collect { it.a.name } }

check('go：ENV BRANCH RELEASE_NOTE FORCE_BUILD BACKUP_ONLY DRY_RUN') {
    assert names(cdParams.call(stack: 'go')) == ['ENV', 'BRANCH', 'RELEASE_NOTE', 'FORCE_BUILD', 'BACKUP_ONLY', 'DRY_RUN']
}
check('flutter（旧写法 flutterParams）：和 cdParams 一致，没有 BACKUP_ONLY，有 DRY_RUN') {
    def n = names(flutterParams.call(testBranch: 'test', prodBranch: 'master'))
    assert n == ['ENV', 'BRANCH', 'RELEASE_NOTE', 'FORCE_BUILD', 'DRY_RUN']
}
check('flutter：生产环境分支默认 master，参数说明用新术语') {
    def p = flutterParams.call([:])
    assert p[0].a.description.contains('master') && p[0].a.description.contains('发布审批')
    assert !p.collect { it.a.description }.join().contains('测试服')
}
if (failed) { System.exit(1) }
