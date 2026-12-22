@Library('jenkins-library@master') _

goCdPipeline(
    projectName         : 'weather-api',
    repo                : 'ssh://mario@coding.moyoung.com:2200/mario/weather-api-golang.git',
    credentialsId       : 'git-mario',
    prodBranch          : 'main',
    testConfirm         : false,

    // CI：Makefile 只有 test（没有 test-ci），显式指定
    testCmd             : 'go vet ./... && go test ./...',

    build               : [
        dockerfile            : 'Dockerfile',
        goImageFromDockerfile : true,
        entry                 : 'weather-api',
    ],

    // 运维/配置文件页面用：Go 服务日志在 docker json-file，容器里没有应用日志目录
    ops                 : [ appLogDir: '' ],

    deploy              : [
        composeFile : 'docker/docker-compose.yaml',
        containerPort: '9501',
        services    : [[ name: 'app', container: 'weather-api',
                         health: [type: 'http', port: '{publishPort}', path: '/healthz', ok: [200]] ]],
    ],

    test                : [ target: 'test-214', publishPort: '9501' ],
    prod                : [ target: 'prod-8', publishPort: '9501' ],
)
