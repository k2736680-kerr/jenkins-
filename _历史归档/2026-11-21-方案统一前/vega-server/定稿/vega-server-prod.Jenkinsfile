@Library('jenkins-library@master') _

// vega-server 正式服流水线。要求和每条的原因见同目录上一级
// 《Jenkins接入方案-正式服.md》，不要按旧的 supervisor / 双容器方案改。
//
// 形态：一个应用 = 一个容器（nginx + php-fpm + 代码）。
// 进程由 start-container 用 wait -n 管理。
// 不用 systemd（rootless 下起不来），不用 supervisor（两个进程不需要）。
//
// 流程：
//   CI 验证 → 跳过测试服 → 审批 → 打 arm64 镜像 → 推广州仓 →
//   SSH 到 10.0.10.14 → compose up → HTTP 健康检查
//
// 注意：
//   1) runtimeImage 显式传入，不靠 TARGETARCH 猜架构
//   2) testBranch 和 prodBranch 都是 main，发正式必须 TARGET=prod
//   3) skipTestDeploy=true 时，正式阶段必须自己构建镜像，不能复用测试服镜像
//   4) prodMigrate=false，旁路阶段不动现网库
//   5) 日志：LOG_CHANNEL=stderr → Docker → OTel

phpCdPipeline(
    projectName              : 'vega-server',
    repo                     : 'git@github.com:mario-moyoung/vega-server.git',
    credentialsId            : 'git-mario',

    // ---------------- CI ----------------
    image                    : 'php:8.2-cli',
    ciImage                  : 'runtime',
    composerIgnorePlatformReqs: 'php,ext-imagick,ext-grpc',
    composerAudit            : 'warn',
    env                      : [
        APP_ENV         : 'testing',
        APP_KEY         : 'base64:MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=',
        DB_CONNECTION   : 'sqlite',
        DB_DATABASE     : ':memory:',
        CACHE_DRIVER    : 'array',
        SESSION_DRIVER  : 'array',
        QUEUE_CONNECTION: 'sync',
        MAIL_MAILER     : 'array',
    ],
    timeoutMinutes           : 30,

    // ---------------- 分支与发布轨道 ----------------
    testBranch               : 'main',
    prodBranch               : 'main',
    // 两条分支同名。发正式要在构建参数里设 TARGET=prod，否则会走测试轨。
    enableProd               : true,
    requireAiReview          : false,
    // 本阶段只接正式服。跳过之后，正式部署不能再假设测试服已经推过镜像。
    skipTestDeploy           : true,

    // ---------------- 仓库与业务镜像 ----------------
    registryCredential       : 'volcengine-registry',
    dingtalkCredential       : 'dingtalk-webhook',
    deployMode               : 'image',
    imageRepo                : 'moyoung-cn-guangzhou.cr.volces.com/service/vega-server',
    dockerfileDir            : 'docker/8.5-fpm',
    runtimeImage             : 'moyoung-cn-guangzhou.cr.volces.com/service/php-runtime:8.5-fpm-arm64',
    imagePlatform            : 'linux/arm64',
    prodImagePlatform        : 'linux/arm64',

    // ---------------- 正式服 ----------------
    prodDeployTarget         : 'prod-14',
    prodHost                 : '10.0.10.14',
    prodSshCredential        : 'prod-deploy-ssh',
    prodSshUser              : 'deploy',
    prodPublishPort          : '19999',
    prodHealthHost           : '10.0.10.14',
    prodHealthPath           : '/admin/auth/login',
    prodHealthPort           : '',
    prodEnvFile              : '/data/stacks/vega-server/.env',
    prodMigrate              : false,
    prodMigrateCmd           : 'php artisan migrate --force',

    hostGateway              : '10.0.10.14',

    // 首次切换：清掉旧单容器 / 旧双容器名，避免占端口
    legacyContainers         : 'vega-server vega-php vega-nginx',
    allowNoRollbackFirstRun  : true
)

/*
 * 复用规则：其他 PHP 项目只改项目参数。
 * 部署脚本、目录规范、单容器形态从共享库 / 定稿统一提供。
 */
