// CD 段参数（运维 ACTION / webhook 解析在现网 Jenkinsfile，只换 goCdPipeline 参数）。
// 现网：@Library('jenkins-library@master')
// 对齐 vega-api：goImageFromDockerfile + 仓内 Dockerfile/compose。

@Library('jenkins-library@master') _

// ... 现有 ACTION 分支、releaserSubmitters、配置发布等保持不动 ...
// ACTION=流水线 时调用：

goCdPipeline(
    projectName       : 'martechmng-be',
    repo              : 'https://github.com/Ad-Quanta/martechmng-be.git',
    credentialsId     : 'github-token',
    branch            : cdBranch,
    testBranch        : 'test',
    prodBranch        : 'master',
    // 2026-11-27 实测：build worker 已能 SSH 正式 Tailscale 100.105.26.78:8722，CD 不必绑 155。
    // 运维 ACTION（重启/配发）仍 node("test-host") → 节点显示名「155」。
    deployLabel       : 'test-host',   // 只有 155 通 Tailscale 正式机
    image             : 'moyoung-cn-guangzhou.cr.volces.com/service/go-build:1.26-r2',
    testCmd           : 'make test-ci',
    checkMigrations   : true,
    dingtalkCredential: 'dingtalk-webhook',
    registryCredential: 'volcengine-registry',
    requireAiReview   : false,  // hook 仍看 bot；CD 内不再卡 AI
    env               : [
        GOPROXY              : 'https://goproxy.cn,direct',
        SERVICES_COVER_MIN   : '90',
        HANDLERS_COVER_MIN   : '90',
        MIDDLEWARE_COVER_MIN : '90',
    ],

    imageRepo         : 'moyoung-cn-guangzhou.cr.volces.com/ad_products/martechmng-be',
    build             : [
        dockerfile            : 'Dockerfile',
        goImageFromDockerfile : true,
        runtimeImage          : 'moyoung-cn-guangzhou.cr.volces.com/service/go-runtime:alpine3.20-r4-{arch}',
        entry                 : 'server',
    ],

    test              : [
        target: 'test-155', host: '10.0.30.155', sshUser: 'hadoop',
        sshCredential: 'martech-test-ssh',
        publishPort: '8082', platform: 'linux/amd64',
        envFile: '/data/stacks/martechmng-be/otel.env',
        mounts: [
            [src: '/home/hadoop/Projects/martechmng-be/config.yaml',       dst: '/app/config.yaml',       mode: 'ro'],
            [src: '/home/hadoop/Projects/martechmng-be/pkg/storage/admob', dst: '/app/pkg/storage/admob', mode: 'rw'],
        ],
    ],
    prod              : [
        target: 'prod-tencent', host: '100.105.26.78', sshPort: '8722',
        sshCredential: 'prod-ssh',
        // 正式 host 网络；探活 = 正式 config server.port（现网 2053）
        publishPort: '2053', platform: 'linux/amd64',
        imageRepo: 'moyoung-ap-southeast-1.cr.volces.com/ad_products/martechmng-be',
        envFile: '/data/stacks/martechmng-be/otel.env',
        mounts: [
            [src: '/data/stacks/martechmng-be/config.yaml', dst: '/app/config.yaml',       mode: 'ro'],
            [src: '/data/stacks/martechmng-be/admob',       dst: '/app/pkg/storage/admob', mode: 'rw'],
        ],
        deploy: [
            services: [[
                name     : 'app',
                container: 'martechmng-be',
                ports    : [],
                compose  : [network_mode: 'host', stop_grace_period: '60s'],
                health   : [type: 'http', port: '2053', path: '/', ok: [200, 401, 404]],
            ]],
        ],
    ],

    deploy            : [
        containerPort : '8082',
        composeFile   : 'docker/docker-compose.yaml',
        healthWaitSec : 180,
        logging       : [driver: 'json-file', options: ['max-size': '100m', 'max-file': '7']],
        services      : [[
            name     : 'app',
            container: 'martechmng-be',
            health   : [type: 'http', path: '/', ok: [200, 401, 404]],
        ]],
    ],

    apiDocs           : [
        cmd           : 'go install github.com/swaggo/swag/cmd/swag@v1.16.6 && swag init -g cmd/server/main.go -o docs/api --parseDependency --parseInternal',
        pushBranch    : 'test',
        commitMessage : 'chore: update swagger docs',
    ],
)
