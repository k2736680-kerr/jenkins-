// 新 Go 项目。复制后只改与默认值不同的字段。参数由流水线生成，不要写 properties。
// 发布：侧栏「发布」。推代码不自动部署。先 DRY_RUN，再发测试环境。
@Library('jenkins-library@master') _

goCdPipeline(
    projectName: 'your-app',
    repo       : 'https://github.com/Ad-Quanta/your-app.git',
    build      : [
        dockerfile           : 'Dockerfile',
        goImageFromDockerfile: true,
        entry                : 'your-app',
    ],
    deploy     : [
        composeFile  : 'docker/docker-compose.yaml',
        containerPort: '8080',
        services     : [[
            name     : 'app',
            container: 'your-app-app',
            health   : [type: 'http', path: '/healthz', ok: [200]],
        ]],
    ],
    test       : [target: 'test-214', publishPort: '18000'],
    prod       : [target: 'prod-5', publishPort: '18000'],
)
