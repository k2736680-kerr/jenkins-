// 验证用。不要替换现有 martechmng-be-ci。
// 全局库登记名是 jenkins-library，版本用 master。

@Library('jenkins-library@master') _

goPipeline(
    repo: 'https://github.com/Ad-Quanta/martechmng-be.git',
    branch: 'test',
    credentialsId: 'github-token',
    image: 'golang:1.27.4',
    testCmd: 'make test-ci',
    checkMigrations: true,
    env: [
        GOPROXY              : 'https://goproxy.cn,direct',
        SERVICES_COVER_MIN  : '90',
        HANDLERS_COVER_MIN  : '90',
        MIDDLEWARE_COVER_MIN: '90'
    ]
)
