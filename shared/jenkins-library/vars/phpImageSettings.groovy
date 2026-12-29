// 把 PHP 项目 Jenkinsfile 里的参数整理成发布配置。与 goImageSettings 的结构一致，
// 只是没有 Go 编译相关字段。默认值都在这里，别处不再写。
//
// 约定（PHP 标准模板）：
//   业务仓根 Dockerfile            用 ARG TARGETARCH 选基础镜像，一个文件打 amd64/arm64
//   业务仓 docker/docker-compose.yaml  占位符版（__IMAGE__ / __PUBLISH_PORT__ / __STACK__ / __ENV_FILE__ / __VOLUME_ROOT__）
//   业务仓 docker/health.txt        发布后验收清单
//   业务仓 docker/*.conf            每次发布覆盖到 /data/stacks/<project>/
//   /data/stacks/<project>/         只放 .env(600)、current-image 和 docker-compose.override.yaml
//
// 项目只写与默认值不同的部分。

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
    def dockerfile = txt(d.dockerfile, 'Dockerfile')
    def containerPort = txt(d.containerPort, '80')
    // 缺省关闭。只有显式 true 才跑正式阶段；关掉时 prod 可以不写 host / publishPort / sshCredential。
    def enableProd = (cfg.enableProd == true || cfg.enableProd?.toString() == 'true')
    def laravelProjects = ['vega-server', 'pollux', 'phact', 'deneb', 'fusionhub', 'proxima', 'spica', 'crp-server']
    def migrationMode = txt(cfg.migrationMode, laravelProjects.contains(project) ? 'laravel' : 'bytebase').toLowerCase()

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
        // enableProd=false 时不部署正式，prod 的 host / publishPort / sshCredential 都不要求。
        if (!(name == 'prod' && !enableProd) && !publishPort) {
            throw new IllegalArgumentException("缺少 ${name}.publishPort")
        }
        def explicitFalse = (raw.migrate == false || raw.migrate?.toString() == 'false')
        def migrate = (migrationMode == 'laravel')
            ? ((name in ['test', 'prod']) && !explicitFalse)
            : ((raw.migrate != null) ? (raw.migrate == true || raw.migrate?.toString() == 'true')
                : (cfg.migrate == true || cfg.migrate?.toString() == 'true'))
        def defaultLaravelCmd = '''if [ ! -f artisan ]; then
  echo "ERROR: artisan not found in $(pwd)"
  exit 1
fi
echo "=== MIGRATION_PREVIEW_BEGIN ==="
php artisan migrate --pretend --force
echo "=== MIGRATION_PREVIEW_END ==="
echo "== Laravel migration execute =="
php artisan migrate --force'''
        def migrateCmd = txt(raw.migrateCmd, cfg.migrateCmd, (migrationMode == 'laravel') ? defaultLaravelCmd : 'php artisan migrate --force')
        // 迁表：切容器前用新镜像跑一次。失败不切换（deploy.sh 的 pre-deploy 语义）
        def preDeploy = migrate ? [
            cmd           : migrateCmd,
            migration     : true,
            network       : txt(d.migrateNetwork, 'bridge'),
            mountEnvAsFile: (migrationMode == 'laravel'),
            addHostGateway: (migrationMode == 'laravel'),
        ] : [:]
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
                buildArgs : asMap(d.buildArgs),
            ],
            deploy            : [
                containerPort: containerPort,
                composeFile  : composeFile,
                configDir    : configDir,
                healthFile   : healthFile,
                // PHP 的健康检查在业务仓 health.txt；下面两项留着给 imageDeploy 的兜底路径
                services     : [],
                mounts       : [],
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
        enableProd        : enableProd,
        migrationMode     : migrationMode,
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
