// PHP CI/CD（单任务）。骨架在 cdCore：构建验证 → 部署测试 → 发布审批 → 部署生产 →（可选）备用服。
//
// CI：build 节点，dockerTest + phpSettings 默认检查项（composer install / audit / php -l / phpunit / 静态分析）。
// CD：业务仓 Dockerfile 打镜像推仓库，目标机只 pull + compose up（resources/deploy.sh），失败回滚上一版镜像。
//
// 业务仓约定（PHP 标准模板，详见 docker/README.md）：
//   根 Dockerfile                      ARG TARGETARCH，一份文件打 amd64/arm64
//   docker/docker-compose.yaml         占位符版
//   docker/health.txt                  发布后验收清单
//   docker/*.conf                      每次发布覆盖到 /data/stacks/<project>/

def call(Map cfg = [:]) {
    cdCore('php', cfg, [
        settings: { Map c -> [resolved: phpSettings(c), img: phpImageSettings(c)] },
        verify: { Map x, Object plan ->
            // PHP CI/镜像构建共用：腾讯云 composer dist 预取脚本（worker 上 HTTP/2 常 567）
            writeFile file: '.ci/composer-prefetch-tencent.php', text: libraryResource('php-ci/composer-prefetch-tencent.php')
            dockerTest(image: x.resolved.image, testCmd: x.resolved.testCmd, env: x.resolved.env,
                       registryCredential: x.img.registryCredential)
        },
        build: { Map x, Object plan -> phpImageBuild(x.img, plan) },
        stash: { Map x ->
            def includes = [x.img.envs.test.deploy.composeFile]
            def cd = x.img.envs.test.deploy.configDir
            if (cd) {
                includes << "${cd}/*"
            }
            if (!(x.img.migrationMode in ['laravel', 'none'])) {
                bytebaseMigration.pack(x.img.project)
            } else {
                env.CD_BB_ENABLED = 'false'
                echo "Migration mode=${x.img.migrationMode}: skip Bytebase pack"
            }
            stash name: x.stashName, includes: includes.join(',')
            echo "stashed deploy assets: ${includes.join(', ')}"
        },
        unstash: { Map x -> unstash x.stashName },
        descExtra: { Map x -> bytebaseMigration.descLink() ?: '' },
        afterTestDeploy: { Map x ->
            if (x.img.enableProd != false && x.img.migrationMode == 'laravel') {
                try {
                    imageDeploy.preview(x.img, 'prod')
                } catch (Throwable t) {
                    echo "WARN: 生产库预演失败：${t.message}"
                    env.CD_MIGRATION_HAS_CHANGE = 'true'
                    env.CD_MIGRATION_SUMMARY = '⚠️ 生产库预演失败（请核对控制台日志）'
                }
            }
        },
        approvalNotice: { Map x -> bytebaseMigration.approvalNotice() ?: '' },
    ])
}
