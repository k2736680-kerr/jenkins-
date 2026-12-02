@Library('jenkins-library@master') _

// vega-server 流水线（目标版，2026-11-21）
//
// ⚠️ 这一版要等共享库按《发布方案.md》§3-§9 改完才能用。
//    共享库改完之前，Jenkins 任务里跑的仍是第 62 次成功时的旧脚本（见 发布方案.md §0）。
//
// 流程、每个参数的意思和原因：projects/vega-server/发布方案.md
//   test 分支：CI → 打 amd64 镜像 → 部署测试服 214
//   main 分支：CI → 打 amd64 镜像 → 部署测试服 214 → 审批 → 打 arm64 镜像 → 部署正式服 10.0.10.5
// 其他 PHP 项目：复制本文件，只改参数。

phpCdPipeline(
    projectName        : 'vega-server',
    repo               : 'git@github.com:mario-moyoung/vega-server.git',
    credentialsId      : 'git-mario',
    testBranch         : 'test',
    prodBranch         : 'main',
    requireAiReview    : false,      // PHP 还没接 Webhook 和 AI 门禁，先关
    enableProd         : true,

    // ---------------- CI ----------------
    composerIgnorePlatformReqs: 'php,ext-imagick,ext-grpc',
    composerAudit      : 'warn',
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
    timeoutMinutes     : 30,

    // ---------------- 镜像 ----------------
    imageRepo          : 'moyoung-cn-guangzhou.cr.volces.com/service/vega-server',
    registryCredential : 'volcengine-registry',
    dingtalkCredential : 'dingtalk-webhook',
    phpVersion         : '8.5',            // 推出基础镜像 php-runtime:8.5-fpm-<架构>
    imagePlatform      : 'linux/amd64',    // 测试服 214
    prodImagePlatform  : 'linux/arm64',    // 正式服 10.0.10.5，和测试不同 → 正式重打一张

    // ---------------- 测试服 214 ----------------
    testDeployTarget   : 'test-214',
    deployHost         : '10.0.80.214',
    deploySshCredential: 'vega-test-ssh',
    deploySshUser      : 'deploy',
    publishPort        : '8180',
    deployContainer    : 'develoment',      // 反代容器，域名 vega.test.moyoung.com 走它的 :81
    deployHealthHost   : 'vega.test.moyoung.com',
    deployHealthPort   : '81',
    deployHealthPath   : '/admin/auth/login',
    envFile            : '/data/stacks/vega-server/.env',
    migrate            : true,

    // ---------------- 正式服 10.0.10.5 ----------------
    prodDeployTarget   : 'prod-14',
    prodHost           : '10.0.10.5',
    prodSshCredential  : 'prod-deploy-ssh',
    prodSshUser        : 'deploy',
    prodPublishPort    : '19999',
    prodHealthHost     : '10.0.10.5',
    prodHealthPort     : '',
    prodHealthPath     : '/admin/auth/login',
    prodEnvFile        : '/data/stacks/vega-server/.env',
    prodMigrate        : false,             // 宝塔 :80 还连着同一个正式库，见 发布方案.md §7
    hostGateway        : '10.0.10.5',
)
