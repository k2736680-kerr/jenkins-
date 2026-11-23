// PHP CI/CD：deployMode=image；发布账号 deploy；目录 /data/stacks|volumes|logs
// PHP 主版本须与运行时一致（本例 8.2）。test → 测试服；main → 正式服（enableProd）。

@Library('jenkins-library@master') _

phpCdPipeline(
    projectName         : 'vega-server',
    repo                : 'git@github.com:mario-moyoung/vega-server.git',
    credentialsId       : 'git-mario',
    image               : 'php:8.2-cli',
    composerIgnorePlatformReqs: 'php,ext-imagick,ext-grpc',
    composerAudit       : 'warn',
    testBranch          : 'test',
    prodBranch          : 'main',
    enableProd          : false,
    requireAiReview     : false,
    dingtalkCredential  : 'dingtalk-webhook',
    registryCredential  : 'volcengine-registry',
    deployMode          : 'image',
    imageRepo           : 'moyoung-ap-southeast-1.cr.volces.com/service/vega-server',
    dockerfileDir       : 'docker/8.2-prod',
    publishPort         : '8180',
    testDeployTarget    : 'test-214',
    deployHost          : '10.0.80.214',
    deploySshCredential : 'vega-test-ssh',
    deploySshUser       : 'deploy',
    envFile             : '/data/stacks/vega-server/.env',
    migrate             : true,
    deployContainer     : 'develoment',
    deployHealthHost    : 'vega.test.moyoung.com',
    deployHealthPath    : '/admin/auth/login',
    deployHealthPort    : '81'
)
