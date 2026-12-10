// 在当前工作区执行 docker 测试。调用前必须已经检出代码。
// docker pull 走 daemon：worker 上 daemon 若未配代理，直连 Docker Hub 常失败。
// 短名/官方库镜像拉失败时，自动改走 daoCloud 镜像源再 tag 回原名。
// 私有仓（*.volces.com / *.cr.volces.com）在提供 registryCredential 时用独立临时 DOCKER_CONFIG 登录；
// login 之后 pull 失败则直接失败，不再走 DaoCloud / docker.io library 回退。
// 注意：脚本必须是 POSIX sh（agent 上 sh 常为 dash），禁止 bash 数组/嵌套函数。

def call(Map cfg = [:]) {
    def image = (cfg.image ?: '').toString().trim()
    def testCmd = (cfg.testCmd ?: '').toString()
    def extraEnv = cfg.env instanceof Map ? cfg.env : [:]
    def entrypoint = (cfg.entrypoint ?: '').toString().trim()
    def regCred = (cfg.registryCredential ?: '').toString().trim()
    def packed = com.company.JenkinsUtils.packDocker(extraEnv, image, testCmd)
    def epFlag = entrypoint ? "--entrypoint ${entrypoint}" : ''
    def evalScript = 'eval "$TEST_CMD"'
    def q = "'"
    def runArgs = entrypoint
        ?  '-c ' + q + evalScript + q
        :  'sh -c ' + q + evalScript + q

    def runBody = {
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
                  case "\$img" in
                    *.volces.com/*|*.cr.volces.com/*)
                      dcfg="\$(mktemp -d)"
                      rc=1
                      if [ -n "\${REGISTRY_PASSWORD:-}" ] && [ -n "\${REGISTRY_USER:-}" ]; then
                        host="\${img%%/*}"
                        if printf '%s' "\$REGISTRY_PASSWORD" | DOCKER_CONFIG="\$dcfg" docker login "\$host" --username "\$REGISTRY_USER" --password-stdin >/dev/null; then
                          DOCKER_CONFIG="\$dcfg" docker pull "\$img" && rc=0 || rc=\$?
                        fi
                      else
                        DOCKER_CONFIG="\$dcfg" docker pull "\$img" && rc=0 || rc=\$?
                      fi
                      rm -rf "\$dcfg"
                      if [ "\$rc" -eq 0 ]; then
                        return 0
                      fi
                      echo "private registry pull failed, no mirror fallback: \$img"
                      return 1
                      ;;
                  esac
                  if docker pull "\$img"; then
                    return 0
                  fi
                  short="\$img"
                  case "\$img" in
                    docker.io/library/*) short="\${img#docker.io/library/}" ;;
                    library/*)          short="\${img#library/}" ;;
                  esac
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
                docker run --rm \\
                  ${epFlag} \\
                  ${packed.flags} \\
                  -v "\$WORKSPACE":/src -w /src \\
                  "\$GO_IMAGE" ${runArgs}
            """
        }
    }

    if (regCred) {
        withCredentials([usernamePassword(credentialsId: regCred, usernameVariable: 'REGISTRY_USER', passwordVariable: 'REGISTRY_PASSWORD')]) {
            runBody()
        }
    } else {
        runBody()
    }
}
