// 新 PHP 项目。业务仓根 Dockerfile + docker/（compose、health.txt、conf）。
// 参数由流水线生成，不要写 properties。发布走侧栏「发布」，先 DRY_RUN。
// Codeup / mario-moyoung 仓库把 credentialsId 写成 git-mario；Ad-Quanta 仓库可省略，默认 github-token。
@Library('jenkins-library@master') _

phpCdPipeline(
    projectName  : 'your-app',
    repo         : 'git@codeup.aliyun.com:5f53a99c6207a1a8b17fadc3/moyoung/your-app.git',
    credentialsId: 'git-mario',
    deploy       : [
        composeFile: 'docker/docker-compose.yaml',
        configDir  : 'docker',
        healthFile : 'docker/health.txt',
    ],
    test         : [target: 'test-214', publishPort: '18000'],
    prod         : [target: 'prod-5', publishPort: '18000'],
)
