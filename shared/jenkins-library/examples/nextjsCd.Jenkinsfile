// Next.js CI/CD。test → 测试服自动部署；main → 测试服验收 + 人工审批 → 正式服。
// 业务仓维护 Dockerfile + docker/（compose / health.txt），流水线负责构建、发布、回滚。

@Library('jenkins-library@master') _

properties([parameters(nextjsParams(testBranch: 'test', prodBranch: 'main'))])

nextjsCdPipeline(
    projectName       : 'moy-requestly',
    repo              : 'git@github.com:mario-moyoung/moy-requestly.git',
    credentialsId     : 'git-mario',
    testBranch        : 'test',
    prodBranch        : 'main',
    enableProd        : true,
    requireAiReview   : false,
    notify            : true,

    imageRepo         : 'moyoung-cn-guangzhou.cr.volces.com/service/moy-requestly',
    registryCredential: 'volcengine-registry',
    dingtalkCredential: 'dingtalk-webhook',

    // CI 默认从 Dockerfile ARG NODE_IMAGE 读；也可显式写 image: 'node:26-bookworm'
    // testCmd 默认 npm ci && npm run lint && npm run test:unit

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
        host         : '10.0.80.214',
        sshCredential: 'vega-test-ssh',
        sshUser      : 'deploy',
        platform     : 'linux/amd64',
        publishPort  : '18007',
    ],
    prod              : [
        target       : 'prod-5',
        host         : '10.0.10.5',
        sshCredential: 'prod-deploy-ssh',
        sshUser      : 'deploy',
        platform     : 'linux/arm64',
        publishPort  : '18007',
        migrate      : false,
    ],
)
