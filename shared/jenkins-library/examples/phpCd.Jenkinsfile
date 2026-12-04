// PHP CI/CD（PHP 标准模板）。test → 测试服自动部署；main → 测试服验收 + 人工审批 → 正式服 → 备用服。
// 业务仓只维护 Dockerfile + docker/（compose / health.txt / conf），流水线负责构建、发布、回滚。

@Library('jenkins-library@v5') _

properties([parameters(phpParams(testBranch: 'test', prodBranch: 'main'))])

phpCdPipeline(
    projectName       : 'vega-server',
    repo              : 'git@github.com:mario-moyoung/vega-server.git',
    credentialsId     : 'git-mario',
    testBranch        : 'test',
    prodBranch        : 'main',
    enableProd        : true,
    testConfirm       : true,

    imageRepo         : 'moyoung-cn-guangzhou.cr.volces.com/service/vega-server',
    registryCredential: 'volcengine-registry',

    deploy            : [
        composeFile : 'docker/docker-compose.yaml',
        configDir   : 'docker',
        healthFile  : 'docker/health.txt',
        healthWaitSec: '180',
        keepImages  : '3',
    ],

    test              : [
        target    : 'test-214',
        host      : '10.0.80.214',
        sshCredential: 'vega-test-ssh',
        sshUser   : 'deploy',
        platform  : 'linux/amd64',
        publishPort: '18001',
    ],
    prod              : [
        target    : 'prod',
        host      : '10.0.10.5',
        sshCredential: 'prod-deploy-ssh',
        sshUser   : 'deploy',
        platform  : 'linux/arm64',
        publishPort: '18001',
        migrate   : false,
    ],
    // 备用生产（可选）：同一镜像发到备份机；失败只把构建标黄，不影响正式服
    backup            : [
        target    : 'backup-mini',
        host      : '113.105.118.50',
        sshPort   : '22000',
        sshCredential: 'prod-deploy-ssh',
        sshUser   : 'mario',
        stackDir  : '/Users/mario/docker/vega-server',
        platform  : 'linux/arm64',
        publishPort: '60001',
    ],
)