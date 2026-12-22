@Library('jenkins-library@master') _

nextjsCdPipeline(
    projectName       : 'moy-requestly',
    repo              : 'git@github.com:mario-moyoung/moy-requestly.git',
    credentialsId     : 'git-mario',
    timeoutMinutes    : 120,

    deploy            : [
        composeFile  : 'docker/docker-compose.yaml',
        configDir    : 'docker',
        healthFile   : 'docker/health.txt',
        containerPort: '3000',
        healthWaitSec: '180',
        keepImages   : '3',
    ],

    test              : [
        target       : 'test-214',
        publishPort  : '18007',
    ],
    prod              : [
        target       : 'prod-5',
        publishPort  : '18007',
        migrate      : false,
    ],
    backup            : [
        target       : 'backup-mini',
        stackDir     : '/Users/mario/docker/moy-requestly',
        volumeRoot   : '/Users/mario/docker/moy-requestly/volume',
        publishPort  : '60007',
        migrate      : false,
    ],
)
