// Python CI/CD（单任务）。骨架在 cdCore：构建验证 → 部署测试 → 发布审批 → 部署生产 →（可选）备用服。
//
// CI：build 节点，dockerTest + pythonSettings（默认 uv sync + uv run unittest；Python 全链路 uv，禁止 conda）。
// CD：业务仓 docker/Dockerfile 打镜像推仓库，目标机只 pull + compose up（resources/deploy.sh），失败回滚上一版镜像。
//
// 业务仓约定：
//   docker/Dockerfile              ARG PYTHON_IMAGE；官方 uv + uv sync --frozen --no-dev；运行 .venv；不要把 .env 打进镜像
//   docker/docker-compose.yaml     占位符；INI .env volume；json-file 100m×3；不挂 logs
//   docker/health.txt              发布后验收清单（也可用 deploy.services）
//   docker/.dockerignore           权威 ignore（构建前拷到 context 根）
//
// migrate 默认 false（本项目无迁表）。

def call(Map cfg = [:]) {
    cdCore('python', cfg, [
        settings: { Map c -> [resolved: pythonSettings(c), img: pythonImageSettings(c)] },
        afterCheckout: { Map x ->
            // 检出后才知道 docker/Dockerfile，CI 镜像在这里补齐
            if (!x.resolved.image) {
                def ciImage = cdDockerfileArg('docker/Dockerfile', 'PYTHON_IMAGE')
                if (!ciImage) {
                    error('无法确定 Python 基础镜像：请在业务仓 docker/Dockerfile 里写 ARG PYTHON_IMAGE=python:<version>-slim，或在任务里传 image:')
                }
                x.resolved.image = ciImage
                echo "CI image from docker/Dockerfile ARG PYTHON_IMAGE: ${ciImage}"
                env.CD_PYTHON_IMAGE = ciImage
            }
        },
        verify: { Map x, Object plan ->
            dockerTest(image: x.resolved.image, testCmd: x.resolved.testCmd, env: x.resolved.env,
                       registryCredential: x.img.registryCredential)
        },
        build: { Map x, Object plan -> pythonImageBuild(x.img, plan) },
        stash: { Map x -> cdStashAssets(x, true) },
        unstash: { Map x -> unstash x.stashName },
        approvalNotice: { Map x -> bytebaseMigration.approvalNotice() ?: '' },
    ])
}
