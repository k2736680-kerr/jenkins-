@Library('jenkins-library@master') _

// vega-server：业务仓 Dockerfile + docker/ compose（照 phact 占位符，但目录用 docker/，勿再开 deploy/）
// 这一轮只发测试服 214；enableProd / 钉钉先关。

phpCdPipeline(
    projectName        : 'vega-server',
    repo               : 'git@github.com:mario-moyoung/vega-server.git',
    credentialsId      : 'git-mario',
    testBranch         : 'test',
    prodBranch         : 'main',
    requireAiReview    : false,
    enableProd         : false,
    notify             : false,

    composerIgnorePlatformReqs: 'php,ext-imagick,ext-grpc',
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
    imageRepo          : 'moyoung-cn-guangzhou.cr.volces.com/service/vega-server',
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
    publishPort        : '8180',
    deployContainer    : 'develoment',
    deployHealthHost   : 'vega.test.moyoung.com',
    deployHealthPort   : '81',
    deployHealthPath   : '/admin/auth/login',
    envFile            : '/data/stacks/vega-server/.env',
    hostGateway        : '10.0.80.214',
    allowNoRollbackFirstRun: true,

    prodDeployTarget   : 'prod-5',
    prodHost           : '10.0.10.5',
    prodSshCredential  : 'prod-deploy-ssh',
    prodSshUser        : 'deploy',
    prodPublishPort    : '18001',
    prodHealthHost     : '10.0.10.5',
    prodHealthPath     : '/admin/auth/login',
    prodEnvFile        : '/data/stacks/vega-server/.env',
)
