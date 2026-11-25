// 迁模板后：CD 段改成这样（运维 ACTION / webhook 解析保留现有 Jenkinsfile，只换 goCdPipeline 参数）。
// @Library 先用 go-image；两个项目都稳定后再改回 master（接入方案 §5.10）。

@Library('jenkins-library@go-image') _

// ... 现有 ACTION 分支、releaserSubmitters、配置发布等保持不动 ...
// ACTION=流水线 时调用：

goCdPipeline(
    projectName       : 'martechmng-be',
    repo              : 'https://github.com/Ad-Quanta/martechmng-be.git',
    credentialsId     : 'github-token',
    branch            : cdBranch,
    // CI 用 go-build（含 git/make）；多阶段构建仍用 golang:1.26.10-alpine 作 GO_IMAGE
    image             : 'moyoung-cn-guangzhou.cr.volces.com/service/go-build:1.26-r2',
    testCmd           : 'make test-ci',
    checkMigrations   : true,
    dingtalkCredential: 'dingtalk-webhook',
    registryCredential: 'volcengine-registry',
    testBranch        : 'test',
    prodBranch        : 'master',
    requireAiReview   : true,
    env               : [ GOPROXY: 'https://goproxy.cn,direct',
                          SERVICES_COVER_MIN: '90', HANDLERS_COVER_MIN: '90', MIDDLEWARE_COVER_MIN: '90' ],

    // 测试机在国内 → 广州；正式机在新加坡 ap-singapore → 新加坡仓（见定稿 README）
    imageRepo         : 'moyoung-cn-guangzhou.cr.volces.com/ad_products/martechmng-be',
    build             : [
        dockerfile   : 'Dockerfile',
        // 多阶段：不写 binaries；GO_IMAGE / RUNTIME_IMAGE 传给仓内 Dockerfile
        goBuildImage : 'moyoung-cn-guangzhou.cr.volces.com/service/golang:1.26.10-alpine',
        runtimeImage : 'moyoung-cn-guangzhou.cr.volces.com/service/go-runtime:alpine3.20-r4-{arch}',
    ],

    test              : [
        target: 'test-155', host: '10.0.30.155', sshUser: 'hadoop',
        sshCredential: 'martech-test-ssh',
        publishPort: '8082', platform: 'linux/amd64',
        envFile: '/data/stacks/martechmng-be/otel.env',
        // mounts 仅用于 requireFiles 检查；真实挂载在目标机 override
        mounts: [
            [src: '/home/hadoop/Projects/martechmng-be/config.yaml',       dst: '/app/config.yaml',       mode: 'ro'],
            [src: '/home/hadoop/Projects/martechmng-be/pkg/storage/admob', dst: '/app/pkg/storage/admob', mode: 'rw'],
        ],
    ],
    prod              : [
        target: 'prod-tencent', host: '100.105.26.78', sshPort: '8722',
        sshCredential: 'prod-ssh',
        publishPort: '8082', platform: 'linux/amd64',
        imageRepo: 'moyoung-ap-southeast-1.cr.volces.com/ad_products/martechmng-be',
        envFile: '/data/stacks/martechmng-be/otel.env',
        mounts: [
            [src: '/data/stacks/martechmng-be/config.yaml', dst: '/app/config.yaml',       mode: 'ro'],
            [src: '/data/stacks/martechmng-be/admob',       dst: '/app/pkg/storage/admob', mode: 'rw'],
        ],
        deploy: [
            services: [[
                name: 'app',
                ports: [],
                compose: [network_mode: 'host', stop_grace_period: '60s'],
                health: [type: 'http', port: '8082', path: '/', ok: [200, 401, 404]],
            ]],
        ],
    ],

    deploy            : [
        containerPort : '8082',
        composeFile   : 'deploy/docker-compose.yaml',
        healthWaitSec : 180,
        logging       : [driver: 'json-file', options: ['max-size': '100m', 'max-file': '7']],
        services      : [[
            name: 'app',
            health: [type: 'http', path: '/', ok: [200, 401, 404]],
        ]],
    ],

    apiDocs           : [cmd: 'swag init', pushBranch: 'test', commitMessage: 'update swagger'],
)
