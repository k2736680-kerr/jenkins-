// Next.js CI/CD（单任务）。骨架在 cdCore：构建验证 → 部署测试 → 发布审批 → 部署生产 →（可选）备用服。
//
// CI：build 节点，dockerTest + nextjsSettings（默认 npm ci / lint / test:unit）。
// CD：业务仓 Dockerfile 打镜像推仓库，目标机只 pull + compose up（resources/deploy.sh），失败回滚上一版镜像。
//
// 业务仓约定：
//   根 Dockerfile                      ARG NODE_IMAGE / NODE_RUNTIME_IMAGE，多阶段
//   docker/docker-compose.yaml         同事写法或占位符
//   docker/health.txt                  发布后验收清单（也可用 deploy.services）
//
// migrate 默认 false；为 true 时切换前用新镜像跑 npx prisma migrate deploy。

def call(Map cfg = [:]) {
    cdCore('nextjs', cfg, [
        settings: { Map c -> [resolved: nextjsSettings(c), img: nextjsImageSettings(c)] },
        afterCheckout: { Map x ->
            // 检出后才知道 Dockerfile，CI 镜像在这里补齐
            if (!x.resolved.image) {
                def ciImage = cdDockerfileArg('Dockerfile', 'NODE_IMAGE')
                if (!ciImage) {
                    error('无法确定 Node 版本：请在业务仓 Dockerfile 里写 ARG NODE_IMAGE=node:<version>，或在任务里传 image:')
                }
                x.resolved.image = ciImage
                echo "CI image from Dockerfile ARG NODE_IMAGE: ${ciImage}"
                env.CD_NODE_IMAGE = ciImage
            }
        },
        verify: { Map x, Object plan ->
            dockerTest(image: x.resolved.image, testCmd: x.resolved.testCmd, env: x.resolved.env,
                       registryCredential: x.img.registryCredential)
        },
        build: { Map x, Object plan -> nextjsImageBuild(x.img, plan) },
        stash: { Map x -> cdStashAssets(x, true) },
        unstash: { Map x -> unstash x.stashName },
        approvalNotice: { Map x -> bytebaseMigration.approvalNotice() ?: '' },
    ])
}
