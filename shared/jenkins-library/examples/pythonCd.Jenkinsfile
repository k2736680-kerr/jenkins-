// Jenkins 任务 ai-products/python-insight 的流水线脚本（评审定稿；建任务后以 Jenkins 为准）。
@Library('jenkins-library@master') _

properties([parameters(pythonParams(testBranch: 'test', prodBranch: 'master'))])

pythonCdPipeline(
    projectName       : 'python-insight',
    repo              : 'git@codeup.aliyun.com:5f53a99c6207a1a8b17fadc3/moyoung/python-insight.git',
    credentialsId     : 'git-mario',
    testBranch        : 'test',
    prodBranch        : 'master',
    enableProd        : true,
    requireAiReview   : false,
    notify            : true,

    imageRepo         : 'moyoung-cn-guangzhou.cr.volces.com/service/python-insight',
    registryCredential: 'volcengine-registry',
    dingtalkCredential: 'dingtalk-webhook',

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
        host         : '10.0.80.214',
        sshCredential: 'vega-test-ssh',
        sshUser      : 'deploy',
        platform     : 'linux/amd64',
        publishPort  : '18011',
    ],
    prod              : [
        target       : 'prod-5',
        host         : '10.0.10.5',
        sshCredential: 'prod-deploy-ssh',
        sshUser      : 'deploy',
        platform     : 'linux/arm64',
        publishPort  : '8000',
        migrate      : false,
    ],
)
