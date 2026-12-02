@Library('jenkins-library@master') _

// deneb：业务仓 Dockerfile + docker/（对齐正式服同构；禁止再走共享库 docker/8.5-fpm 强灌）
// test → 214:8184；master：测试服 → 打 arm64 → 人工审批 → 正式服 10.0.10.5:18010。
// 钉钉已开：notify:true

phpCdPipeline(
    projectName        : 'deneb',
    repo               : 'git@codeup.aliyun.com:5f53a99c6207a1a8b17fadc3/moyoung-web/deneb.git',
    credentialsId      : 'git-mario',
    testBranch         : 'test',
    prodBranch         : 'master',
    requireAiReview    : false,
    enableProd         : true,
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
    imageRepo          : 'moyoung-cn-guangzhou.cr.volces.com/service/deneb',
    registryCredential : 'volcengine-registry',

    // 方案 A：跟正式服同一套 —— 仓内 Dockerfile / Dockerfile.x86 + docker/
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
    publishPort        : '8184',
    deployContainer    : 'develoment',
    deployHealthHost   : 'deneb.test.moyoung.com',
    deployHealthPort   : '81',
    deployHealthPath   : '/',
    envFile            : '/data/stacks/deneb/.env',
    hostGateway        : '10.0.80.214',
    allowNoRollbackFirstRun: true,

    prodDeployTarget   : 'prod-5',
    prodHost           : '10.0.10.5',
    prodSshCredential  : 'prod-deploy-ssh',
    prodSshUser        : 'deploy',
    prodPublishPort    : '18010',
    prodHealthHost     : 'deneb.moyoung.com',
    prodHealthPath     : '/',
    prodEnvFile        : '/data/stacks/deneb/.env',
)
