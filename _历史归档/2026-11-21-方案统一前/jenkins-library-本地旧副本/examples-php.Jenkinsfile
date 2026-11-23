// PHP 公共 CI：不传 testCmd 时用模板默认检查项（install/audit/lint/phpunit/可选静态分析）。

@Library('jenkins-library@master') _

phpPipeline(
    repo: 'git@github.com:mario-moyoung/vega-server.git',
    branch: 'dev',
    credentialsId: 'git-mario',
    image: 'composer:2',
    composerIgnorePlatformReqs: 'ext-imagick,ext-grpc'
)
