// 与 goCd.Jenkinsfile 相同：新 Go 项目走 goCdPipeline。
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
