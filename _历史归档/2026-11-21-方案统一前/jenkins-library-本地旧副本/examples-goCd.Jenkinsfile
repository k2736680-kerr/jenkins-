// 新 Go 项目 CD 示例：复制后只改参数。
// test：向 test 提 PR，auto-ci 结论为 No findings 后自动合并并部署（自动审批）。
// master：人合并后自动测发，验收没问题再点一次「发布正式服」。直接推 test 不会构建。
// 部署按《服务器目录标准.md》：/data/stacks/<stack>/docker-compose.yml + /data/volumes/。

@Library('jenkins-library@master') _

goCdPipeline(
    projectName       : 'your-app',
    repo              : 'https://github.com/Ad-Quanta/your-app.git',
    credentialsId     : 'github-token',
    image             : 'golang:1.26',
    testCmd           : 'make test-ci',
    checkMigrations   : false,
    dingtalkCredential: 'dingtalk-webhook',
    registryCredential: 'volcengine-registry',
    apifoxCredential  : 'apifox-token',
    testBranch        : 'test',
    prodBranch        : 'master',
    testDeployTarget  : 'test-xxx',
    prodDeployTarget  : 'prod-xxx',
    deployHost        : '10.0.30.155',
    // 正式发布不写死名单：任务上有发布权限的人都能点，标题写实际点击的人
    env: [
        GOPROXY: 'https://goproxy.cn,direct'
    ]
)
