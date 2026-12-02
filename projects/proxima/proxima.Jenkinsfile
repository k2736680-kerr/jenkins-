@Library('jenkins-library@master') _

// proxima（PHP 多容器：app + scheduler）：业务仓根 Dockerfile（ARG TARGETARCH）+ docker/
// 测试分支 dev；测试 / 正式端口均为 18004；正式须人点「发布正式服」。

properties([parameters(phpParams(testBranch: 'dev', prodBranch: 'master'))])

phpCdPipeline(
    projectName       : 'proxima',
    repo              : 'git@codeup.aliyun.com:5f53a99c6207a1a8b17fadc3/moyoung/proxima.git',
    credentialsId     : 'git-mario',
    testBranch        : 'dev',
    prodBranch        : 'master',
    enableProd        : true,
    notify            : true,

    composerIgnorePlatformReqs: 'php,ext-gd,ext-imagick,ext-grpc',
    composerAudit     : 'warn',
    env               : [
        APP_ENV         : 'testing',
        APP_KEY         : 'base64:MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=',
        DB_CONNECTION   : 'sqlite',
        DB_DATABASE     : ':memory:',
        CACHE_DRIVER    : 'array',
        SESSION_DRIVER  : 'array',
        QUEUE_CONNECTION: 'sync',
        MAIL_MAILER     : 'array',
    ],
    timeoutMinutes    : 45,

    imageRepo         : 'moyoung-cn-guangzhou.cr.volces.com/service/proxima',
    registryCredential: 'volcengine-registry',

    deploy            : [
        composeFile  : 'docker/docker-compose.yaml',
        configDir    : 'docker',
        healthFile   : 'docker/health.txt',
        healthWaitSec: '180',
        keepImages   : '3',
    ],

    test              : [
        target       : 'test-214',
        host         : '10.0.80.214',
        sshCredential: 'vega-test-ssh',
        sshUser      : 'deploy',
        platform     : 'linux/amd64',
        publishPort  : '18004',
        hostGateway  : '10.0.80.214',
    ],
    prod              : [
        target       : 'prod-5',
        host         : '10.0.10.5',
        sshCredential: 'prod-deploy-ssh',
        sshUser      : 'deploy',
        platform     : 'linux/arm64',
        publishPort  : '18004',
        hostGateway  : 'host-gateway',
    ],
)
