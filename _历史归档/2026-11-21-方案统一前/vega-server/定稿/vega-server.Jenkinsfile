@Library('jenkins-library@master') _

// vega-server 定稿流水线（2026-11-19 / r16）
// 正式服请优先用 vega-server-prod.Jenkinsfile（参数已按单容器写死）。
//
// 形态：一个应用一个容器（nginx + php-fpm + 代码）；分层镜像 + compose。
// 当前阶段：**只部署正式服** 10.0.10.14:19999（arm64，rootless）。
//
// 用法：
//   BRANCH=main VERIFY_ONLY=true → 只 CI
//   BRANCH=main TARGET=prod      → CI → 人工审批 → 正式服

phpCdPipeline(
    projectName            : 'vega-server',
    repo                   : 'git@github.com:mario-moyoung/vega-server.git',
    credentialsId          : 'git-mario',

    // ---- CI ----
    image                  : 'php:8.2-cli',      // 兜底；ciImage=runtime 时不用
    ciImage                : 'runtime',          // 先构建运行镜像，再在镜像里验证
    composerIgnorePlatformReqs : 'php,ext-imagick,ext-grpc',
    composerAudit          : 'warn',             // lock 有历史公告，不能硬失败
    env                    : [
        APP_ENV         : 'testing',
        APP_KEY         : 'base64:MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=',
        DB_CONNECTION   : 'sqlite',
        DB_DATABASE     : ':memory:',
        CACHE_DRIVER    : 'array',
        SESSION_DRIVER  : 'array',
        QUEUE_CONNECTION: 'sync',
        MAIL_MAILER     : 'array',
    ],
    timeoutMinutes         : 30,                 // 无日志活动超时

    // ---- 分支 ----
    testBranch             : 'main',
    prodBranch             : 'main',
    enableProd             : true,
    requireAiReview        : false,              // 本模板未接 AI 门禁，必须 false

    // ---- 通用 ----
    dingtalkCredential     : 'dingtalk-webhook',
    registryCredential     : 'volcengine-registry',
    deployMode             : 'image',
    imageRepo              : 'moyoung-ap-southeast-1.cr.volces.com/service/vega-server',
    dockerfileDir          : 'docker/8.5-fpm',   // 单容器：nginx+php-fpm+代码

    // ---- 测试服 ----
    publishPort            : '8180',             // 单容器对外 80 → 宿主端口
    testDeployTarget       : 'test-214',
    deployHost             : '10.0.80.214',
    deploySshCredential    : 'vega-test-ssh',
    deploySshUser          : 'deploy',
    envFile                : '/data/stacks/vega-server/.env',
    migrate                : true,
    // deployContainer / deployHealthPort 只用于「往反代容器写 server 段」，
    // 对应的脚本变量是 PROXY_CONTAINER / PROXY_PORT（**不是** HEALTH_PORT）
    deployContainer        : 'develoment',
    deployHealthHost       : 'vega.test.moyoung.com',
    deployHealthPath       : '/admin/auth/login',
    deployHealthPort       : '81',

    // ---- 正式服 ----
    prodDeployTarget       : 'prod-14',
    prodHost               : '10.0.10.14',
    prodSshCredential      : 'prod-deploy-ssh',
    prodSshUser            : 'deploy',
    prodPublishPort        : '19999',
    prodHealthHost         : '10.0.10.14',
    prodHealthPath         : '/admin/auth/login',
    prodHealthPort         : '',                 // 正式机无独立反代容器，留空
    prodEnvFile            : '/data/stacks/vega-server/.env',
    prodMigrate            : false,              // 旁路阶段不动现网库
    prodImagePlatform      : 'linux/arm64'       // 正式 VM 是 ARM
)
