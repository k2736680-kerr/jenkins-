// 把项目 Jenkinsfile 里的参数整理成发布用的完整配置。所有默认值都在这里，别处不再写默认值。
// 项目只写自己和默认值不同的部分。参数含义见项目文档《发布方案》§5.2。
//
// 预留（项目参数里能改的，不用改模板）：
//   build.dockerfile            业务仓 Dockerfile（必填，跟代码走）
//   build.binaries              有则 worker 先编译再薄 COPY；无则整份 Dockerfile 自编译
//   build.revisionShort         缺省 false。true 时 --build-arg REVISION 传 7 位（同 GIT_SHA）；false 保持 40 位
//   deploy.composeFile          业务仓 compose 路径（新项目必填）；空则仍用 goComposeRender
//   build.* / deploy.*          每个环境可以在 test.* / prod.* 里覆盖
//   deploy.files                额外上传到目标机的文件
//   hooks.*                     部署前后的闭包
//   enableProd                  缺省 true。false 时不要求 prod.host / prod.publishPort / prod.sshCredential

def call(Map cfg = [:]) {
    return normalize(cfg, libraryResource('go/base-images.json'))
}

@NonCPS
def normalize(Map cfg, String baseJson) {
    def base = new groovy.json.JsonSlurperClassic().parseText(baseJson) as Map
    def project = txt(cfg.projectName, 'app')
    // 缺省开启，老项目不写这个参数时正式阶段照旧。显式 false 才关，此时 prod 可以不写。
    def enableProd = !(cfg.enableProd == false || cfg.enableProd?.toString() == 'false')
    def topRepo = txt(cfg.imageRepo)
    if (!topRepo) {
        throw new IllegalArgumentException('缺少参数 imageRepo')
    }
    def regCred = txt(cfg.registryCredential, 'volcengine-registry')
    def topBuild = asMap(cfg.build)
    def topDeploy = asMap(cfg.deploy)
    def testRaw = asMap(cfg.test)
    def prodRaw = asMap(cfg.prod)
    def testPlatform = txt(testRaw.platform, 'linux/amd64')
    def prodPlatform = txt(prodRaw.platform, testPlatform)
    // 备用生产环境（可选）：不写 cfg.backup 就不参与发布
    def backupRaw = asMap(cfg.backup)
    def backupPlatform = txt(backupRaw.platform, prodPlatform)

    def envs = [:]
    def envDefs = [['test', testRaw, testPlatform], ['prod', prodRaw, prodPlatform]]
    if (backupRaw) {
        envDefs << ['backup', backupRaw, backupPlatform]
    }
    envDefs.each { item ->
        def name = item[0] as String
        def raw = item[1] as Map
        def platform = item[2] as String
        def b = merge(topBuild, asMap(raw.build))
        def d = merge(topDeploy, asMap(raw.deploy))
        def arch = platform.contains('arm64') ? 'arm64' : 'amd64'
        def repo = txt(raw.imageRepo, topRepo)
        def stackDir = txt(raw.stackDir, "/data/stacks/${project}")
        def envFile = ''
        if (raw.containsKey('envFile')) {
            envFile = (raw.envFile == false || raw.envFile?.toString() == 'false') ? '' : txt(raw.envFile)
        } else {
            envFile = "${stackDir}/.env"
        }
        def publishPort = txt(raw.publishPort)
        // enableProd=false 时 prod.host / publishPort / sshCredential 不要求；加载阶段本来就不拦，正式部署由 imageDeploy 跳过。
        def containerPort = txt(d.containerPort, '8080')
        def host = txt(raw.host)
        def ctx = [project: project, stackDir: stackDir, publishPort: publishPort,
                   containerPort: containerPort, env: name, arch: arch, host: host]
        def hostGateway = txt(raw.hostGateway, host)
        ctx.hostGateway = hostGateway

        def registry = base.registry as String
        def sub = [registry: registry, arch: arch]
        def goBuildImage = fill(txt(b.goBuildImage, base.goBuild as String), sub)
        def runtimeImage = fill(txt(b.runtimeImage, base.runtime as String), sub)

        // 编译的程序
        def binaries = []
        (b.binaries instanceof List ? b.binaries : []).each { x ->
            def m = asMap(x)
            binaries << [pkg: txt(m.pkg), out: txt(m.out)]
        }
        def entry = txt(b.entry, binaries ? binaries[0].out : '')

        // 服务
        def svcRaw = (d.services instanceof List && d.services) ? d.services : [[:]]
        def services = []
        svcRaw.eachWithIndex { sx, i ->
            def s = asMap(sx)
            def sName = txt(s.name, i == 0 ? 'app' : '')
            if (!sName) {
                throw new IllegalArgumentException("deploy.services[${i}] 缺少 name")
            }
            def ports = s.containsKey('ports') ? (s.ports as List) : (i == 0 ? ['{publishPort}:{containerPort}'] : [])
            ports = expand(ports, ctx)
            def hostPort = publishPort
            if (ports) {
                def first = ports[0].toString()
                def parts = first.split(':')
                hostPort = parts.length >= 2 ? parts[parts.length - 2] : parts[0]
            }
            def h = asMap(s.health)
            if (!h) {
                h = [type: 'running']
            }
            h = [type: txt(h.type, 'running'), path: expand(txt(h.path, '/'), ctx),
                 ok: (h.ok instanceof List && h.ok) ? h.ok.collect { it.toString() } : ['200'],
                 port: expand(txt(h.port, hostPort), ctx), host: expand(txt(h.host), ctx)]
            services << [
                name     : sName,
                container: txt(s.container, i == 0 ? project : "${project}-${sName}"),
                image    : txt(s.image),
                ports    : ports,
                entrypoint: s.entrypoint,
                command  : s.command,
                env      : expand(asMap(s.env), ctx),
                mounts   : s.containsKey('mounts') ? expand(s.mounts as List, ctx) : null,
                health   : h,
                compose  : expand(asMap(s.compose), ctx),
            ]
        }

        def mounts = expand(raw.mounts instanceof List ? raw.mounts : (d.mounts instanceof List ? d.mounts : []), ctx)
        def requireFiles = d.requireFiles instanceof List ? expand(d.requireFiles, ctx) : (envFile ? [envFile] : [])
        mounts.each { mm ->
            def m = asMap(mm)
            if (m.optional != true && m.src && !requireFiles.contains(m.src)) {
                requireFiles << m.src
            }
        }

        envs[name] = [
            name         : name,
            target       : txt(raw.target, name),
            host         : host,
            sshCredential: txt(raw.sshCredential),
            sshUser      : txt(raw.sshUser, 'deploy'),
            sshPort      : txt(raw.sshPort, '22'),
            platform     : platform,
            arch         : arch,
            publishPort  : publishPort,
            stackDir     : stackDir,
            envFile      : envFile,
            secretEnv    : merge(asMap(cfg.secretEnv), asMap(raw.secretEnv)),
            secretYaml   : mergeYaml(asMap(cfg.secretYaml), asMap(raw.secretYaml)),
            hostGateway  : hostGateway,
            imageRepo    : repo,
            registryHost : repo.split('/')[0],
            registryCredential: txt(raw.registryCredential, regCred),
            goBuildImage : goBuildImage,
            runtimeImage : runtimeImage,
            build        : [
                dockerfile: txt(b.dockerfile), binaries: binaries, entry: entry,
                buildArgs : asMap(b.buildArgs), context: txt(b.context, '.'),
                loop      : (b.loop == true || b.loop?.toString() == 'true'),
                goImageFromDockerfile: (b.goImageFromDockerfile == true || b.goImageFromDockerfile?.toString() == 'true'),
                revisionShort: (b.revisionShort == true || b.revisionShort?.toString() == 'true'),
                extraImages: (b.extraImages instanceof List) ? b.extraImages.collect { ex ->
                    def m = asMap(ex)
                    [
                        placeholder  : txt(m.placeholder),
                        dockerfile   : txt(m.dockerfile),
                        imageRepo    : txt(m.imageRepo),
                        prodImageRepo: txt(m.prodImageRepo, m.imageRepo),
                        context      : txt(m.context, b.context, '.'),
                    ]
                } : [],
            ],
            deploy       : [
                containerPort: containerPort,
                composeFile  : txt(d.composeFile),
                services     : services,
                mounts       : mounts,
                requireFiles : requireFiles,
                preDeploy    : asMap(d.preDeploy),
                healthWaitSec: txt(d.healthWaitSec, '120'),
                environment  : expand(asMap(d.environment), ctx),
                extraHosts   : d.extraHosts instanceof List ? expand(d.extraHosts, ctx) : ["host.docker.internal:${hostGateway}".toString()],
                restart      : txt(d.restart, 'unless-stopped'),
                logging      : asMap(d.logging) ?: [driver: 'json-file', options: ['max-size': '50m', 'max-file': '5']],
                composeExtra : expand(asMap(d.composeExtra), ctx),
                files        : d.files instanceof List ? d.files : [],
                keepImages   : txt(d.keepImages, '3'),
            ],
        ]
    }
    return [
        project : project,
        imageRepo: topRepo,
        registryCredential: regCred,
        envs    : envs,
        buildPlatforms: txt(cfg.buildPlatforms, 'auto'),
        enableProd    : enableProd,
    ]
}

@NonCPS
def txt(Object... items) {
    for (def item : items) {
        def s = item?.toString()?.trim()
        if (s && s != 'null') {
            return s
        }
    }
    return ''
}

@NonCPS
def asMap(Object v) {
    return (v instanceof Map) ? new LinkedHashMap(v as Map) : [:]
}

/** 浅合并：b 里有的键整项替换 a。 */
@NonCPS
def merge(Map a, Map b) {
    def out = new LinkedHashMap(a)
    b.each { k, v -> out[k] = v }
    return out
}

@NonCPS
def mergeYaml(Map a, Map b) {
    if (!a && !b) {
        return [:]
    }
    def aKeys = (a.containsKey('keys') && a.keys instanceof Map) ? (a.keys as Map) : a
    def bKeys = (b.containsKey('keys') && b.keys instanceof Map) ? (b.keys as Map) : b
    def file = txt(b.file, a.file, 'config.yaml')
    def keys = new LinkedHashMap()
    aKeys.each { k, v -> keys[k] = v }
    bKeys.each { k, v -> keys[k] = v }
    return keys.isEmpty() ? [:] : [file: file, keys: keys]
}

@NonCPS
def fill(String s, Map sub) {
    def out = s
    sub.each { k, v -> out = out.replace('{' + k + '}', v.toString()) }
    return out
}

/** 递归替换字符串里的 {project} {stackDir} {publishPort} {containerPort} {env} {arch} {host} {hostGateway}。 */
@NonCPS
def expand(Object v, Map ctx) {
    if (v instanceof CharSequence) {
        def out = v.toString()
        ctx.each { k, val -> out = out.replace('{' + k + '}', (val ?: '').toString()) }
        return out
    }
    if (v instanceof Map) {
        def out = new LinkedHashMap()
        (v as Map).each { k, val -> out[k] = expand(val, ctx) }
        return out
    }
    if (v instanceof List) {
        def out = []
        (v as List).each { val -> out << expand(val, ctx) }
        return out
    }
    return v
}
