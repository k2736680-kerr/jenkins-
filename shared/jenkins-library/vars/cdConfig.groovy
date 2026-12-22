// 三层配置合并：company.yaml → stacks/<栈>.yaml → targets.yaml（env.target）→ 项目 Jenkinsfile。
// 后面的覆盖前面的；项目 Jenkinsfile 显式写了的字段永远优先（旧 Jenkinsfile 原样可用）。
//
//   cfg = cdConfig('go', cfg)
//
// 做的事：
//   1. 项目没写的公司级字段（凭据、超时、保留次数…）和栈默认值（prodBranch、enableProd、notify…）补上。
//   2. test / prod / backup 里写了 target: 'prod-5' 的，host / sshPort / sshUser / sshCredential / platform 缺省时从 targets.yaml 补。
//   3. 没写 imageRepo 的：<仓库>/service/<projectName>；测试和生产不同地区时，生产仓自动取生产地区。
//   4. 打印「有效配置摘要」（只有凭据 ID，没有密钥）。
// 闭包（hooks）和其它非 Map 字段原样保留。

def call(String stack, Map cfg = [:]) {
    def company = load('cd/company.yaml')
    def stackDefaults = load("cd/stacks/${stack}.yaml")
    def targets = load('cd/targets.yaml')
    def out = merged(stack, cfg, company, stackDefaults, targets)
    echo summary(stack, out)
    return out
}

/** 栈默认值（给 cdParams / cdDefaultProdBranch 用，不打印）。 */
def stackDefaults(String stack) {
    return load("cd/stacks/${stack}.yaml")
}

def load(String path) {
    return parse(libraryResource(path))
}

@NonCPS
def parse(String text) {
    def data = new org.yaml.snakeyaml.Yaml().load(text)
    return data instanceof Map ? new LinkedHashMap(data as Map) : [:]
}

/** 纯函数：不依赖 Jenkins 步骤，单元测试直接调。 */
@NonCPS
def merged(String stack, Map cfg, Map company, Map stackDefaults, Map targets) {
    def out = new LinkedHashMap(cfg)
    // 1) company + stack：只补缺的顶层字段
    ['credentialsId', 'registryCredential', 'dingtalkCredential', 'timeoutMinutes', 'deployTimeoutMinutes',
     'prodApprovalHours', 'testApprovalHours'].each { k ->
        if (blank(out[k]) && !blank(company[k])) {
            out[k] = company[k]
        }
    }
    stackDefaults.each { k, v ->
        if (blank(out[k])) {
            out[k] = v
        }
    }
    // 2) targets：写了 target 的环境，缺的连接字段补上
    def regions = (company.regions instanceof Map) ? company.regions as Map : [:]
    def regionOf = [:]
    ['test', 'prod', 'backup'].each { envName ->
        def e = out[envName]
        if (!(e instanceof Map)) {
            return
        }
        def em = new LinkedHashMap(e as Map)
        def t = targets[(em.target ?: '').toString()]
        if (t instanceof Map) {
            ['host', 'sshPort', 'sshUser', 'sshCredential', 'platform'].each { k ->
                if (blank(em[k]) && !blank(t[k])) {
                    em[k] = t[k]
                }
            }
            if (t.region) {
                regionOf[envName] = t.region.toString()
            }
        }
        out[envName] = em
    }
    // 3) imageRepo 默认
    def project = (out.projectName ?: '').toString().trim()
    if (blank(out.imageRepo) && project) {
        def testRegion = regionOf.test ?: 'cn'
        def host = regions[testRegion]
        if (host) {
            out.imageRepo = "${host}/service/${project}".toString()
            def prodRegion = regionOf.prod
            def prodEnv = out.prod
            if (prodRegion && prodRegion != testRegion && regions[prodRegion] && prodEnv instanceof Map && blank(prodEnv.imageRepo)) {
                prodEnv.imageRepo = "${regions[prodRegion]}/service/${project}".toString()
            }
        }
    }
    return out
}

@NonCPS
def blank(Object v) {
    return v == null || v.toString().trim() == '' || v.toString() == 'null'
}

@NonCPS
def summary(String stack, Map cfg) {
    def pick = { Map e ->
        e instanceof Map ? [target: e.target, host: e.host, sshPort: e.sshPort, sshUser: e.sshUser, sshCredential: e.sshCredential,
                            platform: e.platform, publishPort: e.publishPort, imageRepo: e.imageRepo] : null
    }
    def view = [
        stack: stack, project: cfg.projectName, prodBranch: cfg.prodBranch, testBranch: cfg.testBranch,
        enableProd: cfg.enableProd, imageRepo: cfg.imageRepo,
        credentialsId: cfg.credentialsId, registryCredential: cfg.registryCredential, dingtalkCredential: cfg.dingtalkCredential,
        timeoutMinutes: cfg.timeoutMinutes, deployTimeoutMinutes: cfg.deployTimeoutMinutes,
        test: pick(cfg.test as Map), prod: pick(cfg.prod as Map), backup: pick(cfg.backup as Map),
    ]
    return '有效配置摘要 ' + groovy.json.JsonOutput.toJson(view)
}
