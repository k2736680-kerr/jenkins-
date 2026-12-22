// 取镜像在仓库里的 digest（sha256:…）。用于把「审批时的镜像」和「部署时的镜像」绑定。
// 尽力而为：取不到（无 buildx、仓库不支持等）返回 ''，调用方跳过 digest 比对，只比对 sha / 目标 / 镜像名。
// 要在装了 docker 的节点上跑。

def call(String image, String registryCredential) {
    if (!image || !registryCredential) {
        return ''
    }
    try {
        def out = ''
        withCredentials([usernamePassword(credentialsId: registryCredential, usernameVariable: 'DIGEST_REG_USER', passwordVariable: 'DIGEST_REG_PASS')]) {
            withEnv(["DIGEST_IMAGE=${image}"]) {
                out = sh(returnStdout: true, script: '''#!/bin/bash
set +x
D=$(mktemp -d); export DOCKER_CONFIG="$D"
printf '%s' "$DIGEST_REG_PASS" | docker login "${DIGEST_IMAGE%%/*}" -u "$DIGEST_REG_USER" --password-stdin >/dev/null 2>&1 || true
docker buildx imagetools inspect "$DIGEST_IMAGE" 2>&1 | awk '/^Digest:/{print $2; exit}' || true
rm -rf "$D"
''').trim()
            }
        }
        def first = out.readLines().find { it.startsWith('sha256:') } ?: ''
        if (!first) {
            echo 'cdImageDigest：取不到镜像 digest，审批只绑定 sha/目标/镜像名'
        }
        return (first ==~ /sha256:[0-9a-f]{64}/) ? first : ''
    } catch (Throwable t) {
        echo "cdImageDigest skipped: ${t.getClass().simpleName}"
        return ''
    }
}
