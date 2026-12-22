// Jenkins 任务 ai-products/python-insight 的流水线脚本。
@Library('jenkins-library@master') _

pythonCdPipeline(
    projectName       : 'python-insight',
    repo              : 'git@codeup.aliyun.com:5f53a99c6207a1a8b17fadc3/moyoung/python-insight.git',
    credentialsId     : 'git-mario',

    deploy            : [
        composeFile  : 'docker/docker-compose.yaml',
        configDir    : 'docker',
        healthFile   : 'docker/health.txt',
        dockerfile   : 'docker/Dockerfile',
        context      : '.',
        containerPort: '8000',
        healthWaitSec: '120',
        keepImages   : '3',
    ],

    test              : [
        target       : 'test-214',
        publishPort  : '18011',
    ],
    prod              : [
        target       : 'prod-5',
        publishPort  : '18012',
        migrate      : false,
    ],
    backup            : [
        target       : 'backup-mini',
        stackDir     : '/Users/mario/docker/python-insight',
        volumeRoot   : '/Users/mario/docker/python-insight/volume',
        publishPort  : '60012',
        migrate      : false,
    ],
)
