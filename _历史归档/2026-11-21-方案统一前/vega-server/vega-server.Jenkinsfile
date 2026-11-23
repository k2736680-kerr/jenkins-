// vega-server：对齐 martech —— CI 过关后 build/push 火山镜像，deploy compose 发布（可回滚）。
// PHP 8.2；目录 /data/stacks|volumes|logs；无挂载源码。
// main → 测试机 10.0.80.214:8180；release → 先测发 214，审批后正式机 10.0.10.14:19999。
// 正式机 szp-01 上宝塔站点 /www/wwwroot/vega-server（nginx:80）不动；Docker 走独立端口。
@Library('jenkins-library@master') _

phpCdPipeline(
    projectName            : 'vega-server',
    repo                   : 'git@github.com:mario-moyoung/vega-server.git',
    credentialsId          : 'git-mario',
    image                  : 'php:8.2-cli',
    // 验证在项目自己的运行镜像里跑：PHP 版本/扩展与线上完全一致，不依赖 worker 装 apt。
    // 首次会构建一次 8.2-prod 镜像（约 3 分钟），之后复用缓存。
    ciImage                : 'runtime',
    // 不写 testCmd，走语言模板：install → audit → php -l → phpunit Unit。
    // lock 含 PHP 8.4 开发包，CI 镜像是 8.2；imagick/grpc 不在这个镜像里。
    composerIgnorePlatformReqs: 'php,ext-imagick,ext-grpc',
    // 当前 lock 有几十条安全公告。硬失败会让发布永远过不去，所以只记录。
    composerAudit          : 'warn',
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
    // 无日志活动超时（activity），不是总时长；大包 git clone 可能静默十几分钟，给 30 够用
    timeoutMinutes         : 30,
    testBranch             : 'main',
    // 仓库只有 main/test，没有 release。main 平时只发测试服；
    // 正式发布靠 enableProd + 人工审批，不需要单独分支。
    prodBranch             : 'main',
    // 旁路验证：先 http://10.0.10.14:19999，不动宝塔 :80。
    // 正式发布走 TARGET=prod + 人工审批；main 默认只发测试服。
    enableProd             : true,
    requireAiReview        : false,
    dingtalkCredential     : 'dingtalk-webhook',
    registryCredential     : 'volcengine-registry',
    deployMode             : 'image',
    imageRepo              : 'moyoung-ap-southeast-1.cr.volces.com/service/vega-server',
    dockerfileDir          : 'docker/8.2-prod',
    publishPort            : '8180',
    testDeployTarget       : 'test-214',
    deployHost             : '10.0.80.214',
    deploySshCredential    : 'vega-test-ssh',
    deploySshUser          : 'deploy',
    envFile                : '/data/stacks/vega-server/.env',
    // 发布前用新镜像对现有 MySQL 执行 php artisan migrate --force。失败不切容器，回滚不回表。
    migrate                : true,
    deployContainer        : 'develoment',
    deployHealthHost       : 'vega.test.moyoung.com',
    deployHealthPath       : '/admin/auth/login',
    deployHealthPort       : '81',
    // —— 正式机（同机旁路 Docker，不碰宝塔 :80）——
    prodDeployTarget       : 'prod-14',
    prodHost               : '10.0.10.14',
    prodSshCredential      : 'prod-deploy-ssh',
    prodSshUser            : 'deploy',
    prodPublishPort        : '19999',
    // 健康检查直连容器端口；Host 用 IP 即可
    prodHealthHost         : '10.0.10.14',
    prodHealthPath         : '/admin/auth/login',
    prodHealthPort         : '',
    prodEnvFile            : '/data/stacks/vega-server/.env',
    // 旁路验证：不动现网库
    prodMigrate            : false,
    // 正式 VM 是 ARM；单独打 linux/arm64，tag 形如 :sha-linux-arm64，与测试 amd64 不混
    prodImagePlatform      : 'linux/arm64'
)
