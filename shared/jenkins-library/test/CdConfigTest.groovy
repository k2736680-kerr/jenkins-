// cdConfig.merged：三层合并、显式优先、跨地区双仓库、旧字段兼容。
@groovy.transform.Field int failed = 0
def check(String name, Closure c) { try { c(); println "PASS  ${name}" } catch (Throwable e) { println "FAIL  ${name}: ${e.message}"; failed++ } }

import org.codehaus.groovy.control.CompilerConfiguration
import org.codehaus.groovy.control.customizers.ImportCustomizer
def cc = new CompilerConfiguration()
cc.addCompilationCustomizers(new ImportCustomizer().addImports('com.cloudbees.groovy.cps.NonCPS'))
def shell = new GroovyShell(this.class.classLoader, new Binding([echo: { Object o -> println o }]), cc)
def cd = shell.parse(new File('vars/cdConfig.groovy'))
def yaml = { String f -> cd.parse(new File(f).text) }
def company = yaml('resources/cd/company.yaml')
def targets = yaml('resources/cd/targets.yaml')
def stackY = { String s -> yaml("resources/cd/stacks/${s}.yaml") }
def merge = { String stack, Map cfg -> cd.merged(stack, cfg, company, stackY(stack), targets) }

check('target 补齐连接字段') {
    def o = merge('go', [projectName: 'x', test: [target: 'test-214', publishPort: '9501'], prod: [target: 'prod-8', publishPort: '9501']])
    assert o.test.host == '10.0.80.214' && o.test.sshCredential == 'vega-test-ssh' && o.test.sshUser == 'deploy' && o.test.platform == 'linux/amd64'
    assert o.prod.host == '10.0.10.8' && o.prod.sshCredential == 'prod-deploy-ssh'
    assert o.test.publishPort == '9501'
}
check('显式字段优先（旧 Jenkinsfile 照常生效）') {
    def o = merge('go', [projectName: 'x', test: [target: 'test-214', host: '1.2.3.4', sshUser: 'root', publishPort: '1']])
    assert o.test.host == '1.2.3.4' && o.test.sshUser == 'root' && o.test.sshCredential == 'vega-test-ssh'
}
check('未知 target 不动') {
    def o = merge('go', [projectName: 'x', prod: [target: 'prod', host: '10.0.10.5', sshPort: '22000']])
    assert o.prod == [target: 'prod', host: '10.0.10.5', sshPort: '22000']
}
check('栈默认：go/python master，php/nextjs main，项目显式优先') {
    assert merge('go', [:]).prodBranch == 'master' && merge('python', [:]).prodBranch == 'master'
    assert merge('php', [:]).prodBranch == 'main' && merge('nextjs', [:]).prodBranch == 'main'
    assert merge('go', [prodBranch: 'main']).prodBranch == 'main'
}
check('公司默认：凭据、超时；显式覆盖') {
    def o = merge('php', [:])
    assert o.credentialsId == 'github-token' && o.registryCredential == 'volcengine-registry' && o.dingtalkCredential == 'dingtalk-webhook' && o.timeoutMinutes == 40
    assert merge('php', [credentialsId: 'git-mario']).credentialsId == 'git-mario'
}
check('enableProd:false 显式保留，notify 默认 true') {
    def o = merge('go', [enableProd: false])
    assert o.enableProd == false && o.notify == true
}
check('跨地区：imageRepo 默认 + 生产仓自动取新加坡') {
    def o = merge('go', [projectName: 'svc', test: [target: 'test-214'], prod: [target: 'prod-tencent']])
    assert o.imageRepo == 'moyoung-cn-guangzhou.cr.volces.com/service/svc'
    assert o.prod.imageRepo == 'moyoung-ap-southeast-1.cr.volces.com/service/svc'
}
check('同地区：只有一个仓') {
    def o = merge('go', [projectName: 'svc', test: [target: 'test-214'], prod: [target: 'prod-8']])
    assert o.imageRepo.endsWith('/service/svc') && !o.prod.containsKey('imageRepo')
}
check('显式 imageRepo 不被改写') {
    def o = merge('go', [projectName: 'svc', imageRepo: 'r/x', test: [target: 'test-214'], prod: [target: 'prod-tencent']])
    assert o.imageRepo == 'r/x' && !o.prod.containsKey('imageRepo')
}
check('hooks 闭包保留') {
    def h = { 1 }
    assert merge('go', [hooks: [beforeTestDeploy: h]]).hooks.beforeTestDeploy.is(h)
}
check('目标机清单完整：每项都有 host/sshCredential/platform/region') {
    targets.each { k, v -> assert v.host && v.sshCredential && v.platform && v.region, k }
}
if (failed) { System.exit(1) }
println 'ALL PASS'
