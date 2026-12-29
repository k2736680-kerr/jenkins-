// cdSecretEnv.normalize / merge 与 *ImageSettings secretEnv 透传单元测试。
@groovy.transform.Field int failed = 0
def check(String name, Closure c) { try { c(); println "PASS  ${name}" } catch (Throwable e) { println "FAIL  ${name}: ${e.message}"; failed++ } }

import org.codehaus.groovy.control.CompilerConfiguration
import org.codehaus.groovy.control.customizers.ImportCustomizer
def cc = new CompilerConfiguration()
cc.addCompilationCustomizers(new ImportCustomizer().addImports('com.cloudbees.groovy.cps.NonCPS'))
def shell = new GroovyShell(this.class.classLoader, new Binding([echo: { Object o -> println o }]), cc)
def sec = shell.parse(new File('vars/cdSecretEnv.groovy'))

check('normalize 正常映射并排序') {
    def o = sec.normalize([Z_TOKEN: 'cred-z', A_PASS: 'cred-a'])
    assert o.keySet().toList() == ['A_PASS', 'Z_TOKEN']
    assert o.A_PASS == 'cred-a' && o.Z_TOKEN == 'cred-z'
}
check('normalize 空/null 返回空 Map') {
    assert sec.normalize(null).isEmpty()
    assert sec.normalize([:]).isEmpty()
}
check('normalize 拦截非法变量名') {
    def threw = false
    try { sec.normalize(['BAD-KEY': 'cred']) } catch (IllegalArgumentException e) { threw = true }
    assert threw
}
check('normalize 拦截空凭据 ID') {
    def threw = false
    try { sec.normalize([DB_PASSWORD: '  ']) } catch (IllegalArgumentException e) { threw = true }
    assert threw
}
check('merge 环境变量覆盖顶层，空值移除') {
    def o = sec.merge([A: 'top-a', B: 'top-b'], [B: 'env-b', A: '', C: 'env-c'])
    assert o == [B: 'env-b', C: 'env-c']
}
check('normalizeYaml / mergeYaml 支持嵌套路径') {
    def y1 = sec.normalizeYaml(['database.password': 'db-cred', 'redis.password': 'r-cred'])
    assert y1.file == 'config.yaml'
    assert y1.keys.keySet().toList() == ['database.password', 'redis.password']
    def y2 = sec.normalizeYaml([file: '/data/stacks/x/config.yaml', keys: ['translation.tencent_cloud.secret_key': 'tc-cred']])
    assert y2.file == '/data/stacks/x/config.yaml'
    assert y2.keys == ['translation.tencent_cloud.secret_key': 'tc-cred']
    def ym = sec.mergeYaml(['database.password': 'top-db', 'redis.password': 'top-r'], [keys: ['database.password': 'env-db']])
    assert ym.file == 'config.yaml'
    assert ym.keys == ['database.password': 'env-db', 'redis.password': 'top-r']
}
check('go/php/python/nextjs ImageSettings 透传 secretEnv') {
    def goS = shell.parse(new File('vars/goImageSettings.groovy'))
    def goBase = new File('resources/go/base-images.json').text
    def goOut = goS.normalize([
        projectName: 'g', imageRepo: 'r/g',
        secretEnv: [DB_PASS: 'g-db', API_KEY: 'g-key'],
        test: [publishPort: '8080', secretEnv: [API_KEY: 'g-test-key']],
        prod: [publishPort: '8080'],
    ], goBase)
    assert goOut.envs.test.secretEnv == [DB_PASS: 'g-db', API_KEY: 'g-test-key']
    assert goOut.envs.prod.secretEnv == [DB_PASS: 'g-db', API_KEY: 'g-key']

    ['php', 'python', 'nextjs'].each { stack ->
        def s = shell.parse(new File("vars/${stack}ImageSettings.groovy"))
        def o = s.normalize([
            projectName: stack, imageRepo: "r/${stack}",
            deploy: [composeFile: 'docker/docker-compose.yaml'],
            secretEnv: [TOKEN: 'top-tok'],
            test: [publishPort: '8080', secretEnv: [TOKEN: 'test-tok']],
            prod: [publishPort: '8080'],
            enableProd: true,
        ])
        assert o.envs.test.secretEnv == [TOKEN: 'test-tok'], stack
        assert o.envs.prod.secretEnv == [TOKEN: 'top-tok'], stack
    }
}
if (failed) { System.exit(1) }
println 'ALL PASS'
