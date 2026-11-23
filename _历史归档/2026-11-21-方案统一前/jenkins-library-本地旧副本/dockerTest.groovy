// 在当前工作区执行 docker 测试。调用前必须已经检出代码。
// docker pull 走 daemon：worker 上 daemon 若未配代理，直连 Docker Hub 常失败。
// 短名/官方库镜像拉失败时，自动改走 daoCloud 镜像源再 tag 回原名。
// 注意：脚本必须是 POSIX sh（agent 上 sh 常为 dash），禁止 bash 数组/嵌套函数。

def call(Map cfg = [:]) {
    def image = (cfg.image ?: '').toString().trim()
    def testCmd = (cfg.testCmd ?: '').toString()
    def extraEnv = cfg.env instanceof Map ? cfg.env : [:]
    // 运行镜像自带 php/nginx/composer，入口脚本会起 nginx 抢 80 端口，CI 必须绕过入口。
    def entrypoint = (cfg.entrypoint ?: '').toString().trim()
    def packed = com.company.JenkinsUtils.packDocker(extraEnv, image, testCmd)
    def epFlag = entrypoint ? "--entrypoint ${entrypoint}" : ''
    // 不覆盖 entrypoint 时用镜像默认入口 + sh -c；覆盖时（运行镜像的入口是 nginx 启动脚本）
    // 直接交给 bash -c 执行 TEST_CMD，不能再叠一层 sh -c。
    def evalScript = 'eval "$TEST_CMD"'
    def q = "'"
    def runArgs = entrypoint
        ?  '-c ' + q + evalScript + q
        :  'sh -c ' + q + evalScript + q
    withEnv(packed.envPairs) {
        sh """
            set -euo pipefail
            ensure_image() {
              img="\$1"
              if docker image inspect "\$img" >/dev/null 2>&1; then
                echo "image ready: \$img"
                return 0
              fi
              echo "pull: \$img"
              if docker pull "\$img"; then
                return 0
              fi
              short="\$img"
              case "\$img" in
                docker.io/library/*) short="\${img#docker.io/library/}" ;;
                library/*)          short="\${img#library/}" ;;
              esac
              # 逐个尝试镜像源（纯 POSIX）
              for m in \\
                "docker.m.daocloud.io/library/\$short" \\
                "docker.m.daocloud.io/docker.io/library/\$short" \\
                "docker.m.daocloud.io/\$img"
              do
                echo "hub pull failed, try mirror: \$m"
                if docker pull "\$m"; then
                  docker tag "\$m" "\$img"
                  echo "tagged \$m -> \$img"
                  return 0
                fi
              done
              echo "all mirrors failed for \$img"
              return 1
            }
            echo "== 测试 image=\${GO_IMAGE} =="
            ensure_image "\${GO_IMAGE}"
            # 有 entrypoint 覆盖时（运行镜像自带 nginx 入口），不能再追加 sh -c，
            # 直接把脚本作为参数交给 shell 执行。
            docker run --rm \\
              ${epFlag} \\
              ${packed.flags} \\
              -v "\$WORKSPACE":/src -w /src \\
              "\$GO_IMAGE" ${runArgs}
        """
    }
}
