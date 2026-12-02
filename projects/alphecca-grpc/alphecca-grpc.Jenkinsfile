@Library('jenkins-library@master') _

// alphecca-grpc（PHP Hyperf + swoole gRPC 单容器）：业务仓根 Dockerfile（ARG TARGETARCH）+ docker/
properties([parameters(phpParams(testBranch: 'dev', prodBranch: 'master'))])

phpCdPipeline(
    projectName       : 'alphecca-grpc',
    repo              : 'git@codeup.aliyun.com:5f53a99c6207a1a8b17fadc3/moyoung/alphecca-grpc.git',
    credentialsId     : 'git-mario',
    testBranch        : 'dev',
    prodBranch        : 'master',
    enableProd        : true,
    notify            : true,

    // CI 需要 swoole（composer test = co-phpunit），php-ci 没有，改用 hyperf 运行时
    image             : 'moyoung-cn-guangzhou.cr.volces.com/service/php-runtime:8.5-hyperf-amd64',
    testCmd           : '''set -euo pipefail
git config --global --add safe.directory "$(pwd)" || true
git config --global --add safe.directory /src || true
composer install --no-interaction --prefer-dist --no-progress
composer test
''',
    composerAudit     : 'warn',
    env               : [
        APP_ENV: 'testing',
    ],
    timeoutMinutes    : 45,

    imageRepo         : 'moyoung-cn-guangzhou.cr.volces.com/service/alphecca-grpc',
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
        publishPort  : '9509',
        hostGateway  : '10.0.80.214',
    ],
    prod              : [
        target       : 'prod-5',
        host         : '10.0.10.5',
        sshCredential: 'prod-deploy-ssh',
        sshUser      : 'deploy',
        platform     : 'linux/arm64',
        publishPort  : '9509',
        hostGateway  : 'host-gateway',
    ],
)
