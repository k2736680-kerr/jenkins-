// 新 Go 项目：复制后只改参数。流程、阶段、部署脚本都在共享库，不用写。
//   test 分支：CI → 打镜像 → 部署测试服
//   main 分支：CI → 打镜像 → 部署测试服 → 审批 → 部署正式服
// 参数含义和默认值：vars/goImageSettings.groovy；基础镜像：resources/go/base-images.json。
// 最少要写的：projectName、repo、credentialsId、imageRepo、build.binaries、test、prod。

@Library('jenkins-library@master') _

properties([parameters(goParams(testBranch: 'test', prodBranch: 'main'))])

goCdPipeline(
    projectName        : 'my-svc',
    repo               : 'git@github.com:xxx/my-svc.git',
    credentialsId      : 'git-xxx',
    testBranch         : 'test',
    prodBranch         : 'main',
    requireAiReview    : false,

    // CI
    image              : 'golang:1.27.4',
    testCmd            : 'go mod verify && go vet ./... && go test -race -count=1 ./...',
    dingtalkCredential : 'dingtalk-webhook',
    registryCredential : 'volcengine-registry',

    // 镜像：按目标机所在地选仓库。国内机器用广州，海外机器用新加坡（写在 prod.imageRepo）
    imageRepo          : 'moyoung-cn-guangzhou.cr.volces.com/service/my-svc',
    build              : [ binaries: [[pkg: './cmd/server', out: 'my-svc']] ],

    // 环境：每个环境一份
    test               : [ target: 'test-xx', host: '10.0.80.xx', sshCredential: 'xxx-test-ssh', publishPort: '8200' ],
    prod               : [ target: 'prod-xx', host: '10.0.10.xx', sshCredential: 'prod-deploy-ssh', publishPort: '20100',
                           platform: 'linux/arm64' ],

    // 部署（默认：一个 app 容器，探 http://127.0.0.1:<publishPort>/ 返回 200/301/302 算活）
    deploy             : [
        containerPort : '8080',
        services      : [[ health: [type: 'http', path: '/healthz', ok: [200]] ]],
    ],

    // 需要时再用的预留项（都不用写）：
    //   test.mounts / prod.mounts            这个环境的挂载，覆盖 deploy.mounts
    //   test.deploy / prod.deploy            这个环境的部署参数，整项覆盖
    //   test.build / prod.build              这个环境的打包参数，整项覆盖
    //   test.sshPort / prod.sshPort          ssh 端口，默认 22
    //   test.imageRepo / prod.imageRepo      这个环境的镜像仓库
    //   deploy.services[].compose            原样合并进该服务的 compose 配置（任意 compose 键）
    //   deploy.composeExtra                  原样合并进 compose 顶层（networks、volumes 等）
    //   deploy.preDeploy                     [cmd: '...']  切换前用新镜像跑一次，失败不切换
    //   deploy.files                         [[content: '...', dst: '{stackDir}/x', mode: '600']]
    //   hooks.afterTestDeploy / afterProdDeploy   部署成功后在 worker 上执行的闭包
)
