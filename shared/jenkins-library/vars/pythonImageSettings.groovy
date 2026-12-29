// 把 Python 项目 Jenkinsfile 里的参数整理成发布配置。结构与 phpImageSettings 一致。
//
// 约定：
//   业务仓 docker/Dockerfile            ARG PYTHON_IMAGE，多阶段；官方 uv + uv sync；默认 dockerfile/context
//   业务仓 docker/docker-compose.yaml  占位符；INI .env 用 volume 挂到 /app/.env；json-file 日志；不挂 logs
//   业务仓 docker/health.txt           发布后验收清单（默认）；也可用 deploy.services
//   业务仓 docker/.dockerignore        权威 ignore；构建前拷到 context 根
//   /data/stacks/<project>/            .env(600)、current-image、docker-compose.override.yaml
//
// 默认：dockerfile=docker/Dockerfile，context='.'，containerPort=8000，migrate=false

def call(Map cfg = [:]) {
    return normalize(cfg)
}

@NonCPS
def normalize(Map cfg) {
    def project = txt(cfg.projectName, 'app')
    def topRepo = txt(cfg.imageRepo)
    if (!topRepo) {
        throw new IllegalArgumentException('缺少参数 imageRepo')
    }
    def regCred = txt(cfg.registryCredential, 'volcengine-registry')
    def d = asMap(cfg.deploy)
    def composeFile = txt(d.composeFile)
    if (!composeFile) {
        throw new IllegalArgumentException('缺少 deploy.composeFile（业务仓 docker/docker-compose.yaml）')
    }
    def configDir = txt(d.configDir, 'docker')
    def healthFile = txt(d.healthFile, configDir ? "${configDir}/health.txt" : '')
    def dockerfile = txt(d.dockerfile, 'docker/Dockerfile')
    def containerPort = txt(d.containerPort, '8000')
    def buildArgs = asMap(d.buildArgs ?: cfg.buildArgs)

    def envs = [:]
    def defs = [['test', asMap(cfg.test), 'linux/amd64'], ['prod', asMap(cfg.prod), null]]
    if (asMap(cfg.backup)) {
        defs << ['backup', asMap(cfg.backup), null]
    }
    defs.each { item ->
        def name = item[0] as String
        def raw = item[1] as Map
        def platform = txt(raw.platform, item[2] as String, txt(asMap(cfg.test).platform, 'linux/amd64'))
        def arch = platform.contains('arm64') || platform.contains('aarch64') ? 'arm64' : 'amd64'
        def stackDir = txt(raw.stackDir, "/data/stacks/${project}")
        def envFile = raw.containsKey('envFile')
            ? ((raw.envFile == false || raw.envFile?.toString() == 'false') ? '' : txt(raw.envFile))
            : "${stackDir}/.env"
        def host = txt(raw.host)
        def publishPort = txt(raw.publishPort)
        if (!publishPort) {
            throw new IllegalArgumentException("缺少 ${name}.publishPort")
        }
        // Python Insight：默认不做迁表
        def migrate = (raw.migrate != null) ? (raw.migrate == true || raw.migrate?.toString() == 'true')
            : (cfg.migrate == true || cfg.migrate?.toString() == 'true')
        def migrateCmd = txt(raw.migrateCmd, cfg.migrateCmd, '')
        def preDeploy = migrate && migrateCmd ? [cmd: migrateCmd, migration: true, network: txt(d.migrateNetwork, 'bridge')] : [:]
        def services = []
        if (d.services instanceof List) {
            services = d.services
        }
        envs[name] = [
            name              : name,
            target            : txt(raw.target, name),
            host              : host,
            sshCredential     : txt(raw.sshCredential, 'prod-deploy-ssh'),
            sshUser           : txt(raw.sshUser, 'deploy'),
            sshPort           : txt(raw.sshPort, '22'),
            platform          : platform,
            arch              : arch,
            publishPort       : publishPort,
            stackDir          : stackDir,
            envFile           : envFile,
            secretEnv         : mergeMap(asMap(cfg.secretEnv), asMap(raw.secretEnv)),
            volumeRoot        : txt(raw.volumeRoot, "/data/volumes/${project}"),
            hostGateway       : txt(raw.hostGateway, host),
            imageRepo         : txt(raw.imageRepo, topRepo),
            registryHost      : txt(raw.imageRepo, topRepo).split('/')[0],
            registryCredential: txt(raw.registryCredential, regCred),
            build             : [
                dockerfile: dockerfile,
                context   : txt(d.context, '.'),
                buildArgs : buildArgs,
            ],
            deploy            : [
                containerPort: containerPort,
                composeFile  : composeFile,
                configDir    : configDir,
                healthFile   : healthFile,
                services     : services,
                mounts       : d.mounts instanceof List ? d.mounts : [],
                requireFiles : envFile ? [envFile] : [],
                preDeploy    : preDeploy,
                healthWaitSec: txt(d.healthWaitSec, '180'),
                files        : d.files instanceof List ? d.files : [],
                keepImages   : txt(d.keepImages, '3'),
            ],
        ]
    }
    return [
        project           : project,
        imageRepo         : topRepo,
        registryCredential: regCred,
        envs              : envs,
        buildPlatforms    : txt(cfg.buildPlatforms, 'auto'),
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

@NonCPS
def mergeMap(Map a, Map b) {
    def out = new LinkedHashMap(a)
    b.each { k, v -> out[k] = v }
    return out
}
