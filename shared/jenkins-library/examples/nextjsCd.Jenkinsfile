// 新 Next.js 项目。参数由流水线生成，不要写 properties。发布走侧栏「发布」，先 DRY_RUN。
@Library('jenkins-library@master') _

nextjsCdPipeline(
    projectName  : 'your-app',
    repo         : 'git@github.com:mario-moyoung/your-app.git',
    credentialsId: 'git-mario',
    deploy       : [
        composeFile  : 'docker/docker-compose.yaml',
        configDir    : 'docker',
        healthFile   : 'docker/health.txt',
        containerPort: '3000',
    ],
    test         : [target: 'test-214', publishPort: '18000'],
    prod         : [target: 'prod-5', publishPort: '18000'],
)
