@Library('jenkins-library@master') _

properties([parameters(phpParams(testBranch: 'test', prodBranch: 'master'))])

// fusionhub（PHP 标准模板，共享库 78be2a5）：业务仓根 Dockerfile（ARG TARGETARCH）+ docker/（compose / health.txt / conf）

phpCdPipeline(
    projectName       : 'fusionhub',
    repo              : 'git@codeup.aliyun.com:5f53a99c6207a1a8b17fadc3/moyoung/fusionhub.git',
    credentialsId     : 'git-mario',
    testBranch        : 'test',
    prodBranch        : 'master',
    enableProd        : true,
    notify            : true,

    // CI 用共享库默认 composer:2（运行时镜像有 entrypoint 会起 supervisord，不能当 CI 镜像）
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

    imageRepo         : 'moyoung-cn-guangzhou.cr.volces.com/service/fusionhub',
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
        publishPort  : '18003',
        hostGateway  : '10.0.80.214',
        migrate      : true,
    ],
    prod              : [
        target       : 'prod-5',
        host         : '10.0.10.5',
        sshCredential: 'prod-deploy-ssh',
        sshUser      : 'deploy',
        platform     : 'linux/arm64',
        publishPort  : '18003',
        hostGateway  : 'host-gateway',
        migrate      : false,
    ],
)
