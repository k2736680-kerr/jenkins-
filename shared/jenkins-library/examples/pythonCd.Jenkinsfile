// 新 Python 项目。参数由流水线生成，不要写 properties。发布走侧栏「发布」，先 DRY_RUN。
@Library('jenkins-library@master') _

pythonCdPipeline(
    projectName  : 'your-app',
    repo         : 'git@codeup.aliyun.com:5f53a99c6207a1a8b17fadc3/moyoung/your-app.git',
    credentialsId: 'git-mario',
    deploy       : [
        composeFile  : 'docker/docker-compose.yaml',
        configDir    : 'docker',
        healthFile   : 'docker/health.txt',
        dockerfile   : 'docker/Dockerfile',
        containerPort: '8000',
    ],
    test         : [target: 'test-214', publishPort: '18000'],
    prod         : [target: 'prod-5', publishPort: '18000'],
)
