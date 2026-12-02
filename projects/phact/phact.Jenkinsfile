@Library('jenkins-library@master') _

// phact：业务仓 Dockerfile + docker/（对齐正式服同构；禁止再走共享库 docker/8.5-fpm 强灌）
// test → 214:8182；compose/stackConf → docker/；只保测服，enableProd 关。
// 钉钉已开：notify:true

phpCdPipeline(
    projectName        : 'phact',
    repo               : 'git@codeup.aliyun.com:5f53a99c6207a1a8b17fadc3/moyoung/phact.git',
    credentialsId      : 'git-mario',
    testBranch         : 'test',
    prodBranch         : 'master',
    requireAiReview    : false,
    enableProd         : false,
    notify             : true,

    composerIgnorePlatformReqs: 'php,ext-gd,ext-imagick,ext-grpc',
    composerAudit      : 'warn',
    ciImage            : 'runtime',
    env                : [
        APP_ENV         : 'testing',
        APP_KEY         : 'base64:MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=',
        DB_CONNECTION   : 'sqlite',
        DB_DATABASE     : ':memory:',
        CACHE_DRIVER    : 'array',
        SESSION_DRIVER  : 'array',
        QUEUE_CONNECTION: 'sync',
        MAIL_MAILER     : 'array',
    ],
    timeoutMinutes     : 45,

    deployMode         : 'image',
    imageRepo          : 'moyoung-cn-guangzhou.cr.volces.com/service/phact',
    registryCredential : 'volcengine-registry',

    useBusinessDockerfile: true,
    dockerfileAmd64    : 'Dockerfile.x86',
    dockerfileArm64    : 'Dockerfile',
    composeFile        : 'docker/docker-compose.yaml',
    stackConfDir       : 'docker',
    stackLayout        : 'storage',

    imagePlatform      : 'linux/amd64',
    prodImagePlatform  : 'linux/arm64',

    testDeployTarget   : 'test-214',
    deployHost         : '10.0.80.214',
    deploySshCredential: 'vega-test-ssh',
    deploySshUser      : 'deploy',
    publishPort        : '8182',
    deployContainer    : 'develoment',
    deployHealthHost   : 'phact.test.moyoung.com',
    deployHealthPort   : '81',
    deployHealthPath   : '/admin/auth/login',
    envFile            : '/data/stacks/phact/.env',
    hostGateway        : '10.0.80.214',
    allowNoRollbackFirstRun: true,

    prodDeployTarget   : 'prod-5',
    prodHost           : '10.0.10.5',
    prodSshCredential  : 'prod-deploy-ssh',
    prodSshUser        : 'deploy',
    prodPublishPort    : '18006',
    prodHealthHost     : 'phact.moyoung.com',
    prodHealthPath     : '/admin/auth/login',
    prodEnvFile        : '/data/stacks/phact/.env',
)
