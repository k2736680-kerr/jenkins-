# -*- coding: utf-8 -*-
import sys
import paramiko

sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)
_, o, _ = c.exec_command(
    "docker exec jenkins cat /var/jenkins_home/jenkins-library-mirror/vars/phpCdPipeline.groovy",
    timeout=60,
)
g = o.read().decode("utf-8", "replace")

old = '''                            withEnv(["CI_IMAGE=${ciImageTag}", "DOCKERFILE_DIR=${dockerfileDir}"]) {
                                sh \'\'\'
                                    set -euo pipefail
                                    # 构建机不直连外网：composer 拉 GitHub 必须走 155 代理
                                    docker build --network=host \\
                                      --build-arg HTTP_PROXY="${HTTP_PROXY:-}" \\
                                      --build-arg HTTPS_PROXY="${HTTPS_PROXY:-}" \\
                                      --build-arg NO_PROXY="${NO_PROXY:-}" \\
                                      -f "${DOCKERFILE_DIR}/Dockerfile" \\
                                      -t "${CI_IMAGE}" .
                                \'\'\'
                            }'''

new = '''                            withEnv([
                                "CI_IMAGE=${ciImageTag}",
                                "DOCKERFILE_DIR=${dockerfileDir}",
                                "RUNTIME_IMAGE=${runtimeImage ?: ''}",
                                "IMAGE_PLATFORM=${imagePlatform ?: prodImagePlatform ?: 'linux/arm64'}",
                            ]) {
                                sh \'\'\'
                                    set -euo pipefail
                                    # CI 运行镜像与线上同架构/同基础层（本项目 arm64）
                                    PLATFORM_ARGS=""
                                    RUNTIME_ARGS=""
                                    if [ -n "${IMAGE_PLATFORM:-}" ]; then PLATFORM_ARGS="--platform ${IMAGE_PLATFORM}"; fi
                                    if [ -n "${RUNTIME_IMAGE:-}" ]; then RUNTIME_ARGS="--build-arg RUNTIME_IMAGE=${RUNTIME_IMAGE}"; fi
                                    docker build --network=host ${PLATFORM_ARGS} \\
                                      --build-arg HTTP_PROXY="${HTTP_PROXY:-}" \\
                                      --build-arg HTTPS_PROXY="${HTTPS_PROXY:-}" \\
                                      --build-arg NO_PROXY="${NO_PROXY:-}" \\
                                      ${RUNTIME_ARGS} \\
                                      -f "${DOCKERFILE_DIR}/Dockerfile" \\
                                      -t "${CI_IMAGE}" .
                                \'\'\'
                            }'''

if old in g:
    g = g.replace(old, new)
    print("CI build patched")
else:
    print("CI block exact match failed, trying loose")
    if 'CI_IMAGE=${ciImageTag}", "DOCKERFILE_DIR=${dockerfileDir}"' in g:
        g = g.replace(
            'withEnv(["CI_IMAGE=${ciImageTag}", "DOCKERFILE_DIR=${dockerfileDir}"])',
            'withEnv(["CI_IMAGE=${ciImageTag}", "DOCKERFILE_DIR=${dockerfileDir}", "RUNTIME_IMAGE=${runtimeImage ?: \'\'}", "IMAGE_PLATFORM=${imagePlatform ?: prodImagePlatform ?: \'linux/arm64\'}"])',
        )
        # inject into sh docker build
        g = g.replace(
            'docker build --network=host \\\n'
            '                                      --build-arg HTTP_PROXY="${HTTP_PROXY:-}" \\\n'
            '                                      --build-arg HTTPS_PROXY="${HTTPS_PROXY:-}" \\\n'
            '                                      --build-arg NO_PROXY="${NO_PROXY:-}" \\\n'
            '                                      -f "${DOCKERFILE_DIR}/Dockerfile" \\\n'
            '                                      -t "${CI_IMAGE}" .',
            'PLATFORM_ARGS=""; RUNTIME_ARGS=""; '
            'if [ -n "${IMAGE_PLATFORM:-}" ]; then PLATFORM_ARGS="--platform ${IMAGE_PLATFORM}"; fi; '
            'if [ -n "${RUNTIME_IMAGE:-}" ]; then RUNTIME_ARGS="--build-arg RUNTIME_IMAGE=${RUNTIME_IMAGE}"; fi; '
            'docker build --network=host ${PLATFORM_ARGS} \\\n'
            '                                      --build-arg HTTP_PROXY="${HTTP_PROXY:-}" \\\n'
            '                                      --build-arg HTTPS_PROXY="${HTTPS_PROXY:-}" \\\n'
            '                                      --build-arg NO_PROXY="${NO_PROXY:-}" \\\n'
            '                                      ${RUNTIME_ARGS} \\\n'
            '                                      -f "${DOCKERFILE_DIR}/Dockerfile" \\\n'
            '                                      -t "${CI_IMAGE}" .',
        )
        print("CI build patched loose")
    else:
        print("FAIL find CI withEnv")

sftp = c.open_sftp()
with sftp.file("/tmp/phpCd.r18f", "w") as f:
    f.write(g)
sftp.close()
_, o, e = c.exec_command(
    "docker cp /tmp/phpCd.r18f jenkins:/tmp/phpCd.r18f && "
    "docker exec -u root jenkins bash -lc '"
    "cp /tmp/phpCd.r18f /var/jenkins_home/jenkins-library-mirror/vars/phpCdPipeline.groovy && "
    "cd /var/jenkins_home/jenkins-library-mirror && "
    "git add vars/phpCdPipeline.groovy && "
    "git -c user.email=r18@local -c user.name=r18 commit -m \"r18f: CI build pass RUNTIME_IMAGE and platform\" && "
    "git log -3 --oneline'",
    timeout=60,
)
print(o.read().decode())
print(e.read().decode()[:400])
c.close()
