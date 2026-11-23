# -*- coding: utf-8 -*-
import sys
import time
import paramiko

sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)

def run(cmd, timeout=180):
    _, o, e = c.exec_command(cmd, timeout=timeout)
    return o.read().decode("utf-8", "replace"), e.read().decode("utf-8", "replace")

out, _ = run(
    "docker exec jenkins cat /var/jenkins_home/jenkins-library-mirror/vars/phpCdPipeline.groovy"
)
src = out

old = '''                    # set -u 下空变量会直接失败，必须给默认值
                    if [ -n "${IMAGE_PLATFORM:-}" ]; then
                      PLATFORM_ARGS="--platform ${IMAGE_PLATFORM}"
                      echo "build platform ${IMAGE_PLATFORM} image ${FULL_IMAGE} prebuilt=${need_prebuilt}"
                      # 跨架构需要 buildx；无 buildx 时退回 docker build --platform（需宿主已注册 binfmt）
                      if docker buildx version >/dev/null 2>&1; then
                        docker buildx build --network=host --load ${PLATFORM_ARGS} ${PROXY_ARGS} ${RUNTIME_IMAGE_ARGS} ${PREBUILT_ARGS} \\
                          -f "${DOCKERFILE_DIR}/Dockerfile" -t "${FULL_IMAGE}" .
                      else
                        docker build --network=host ${PLATFORM_ARGS} ${PROXY_ARGS} ${RUNTIME_IMAGE_ARGS} ${PREBUILT_ARGS} \\
                          -f "${DOCKERFILE_DIR}/Dockerfile" -t "${FULL_IMAGE}" .
                      fi
                    else
                      echo "docker build ${FULL_IMAGE}"
                      docker build --network=host ${PROXY_ARGS} ${RUNTIME_IMAGE_ARGS} ${PREBUILT_ARGS} \\
                        -f "${DOCKERFILE_DIR}/Dockerfile" -t "${FULL_IMAGE}" .
                    fi
                    HOST="${FULL_IMAGE%%/*}"
                    echo "docker login ${HOST}"
                    printf '%s' "$REGISTRY_PASSWORD" | docker login "$HOST" --username "$REGISTRY_USER" --password-stdin >/dev/null
                    echo "docker push ${FULL_IMAGE}"
                    docker push "${FULL_IMAGE}"'''

new = '''                    # 先 login：FROM RUNTIME_IMAGE / push 都需要仓库凭证
                    HOST="${FULL_IMAGE%%/*}"
                    if [ -n "${RUNTIME_IMAGE:-}" ]; then HOST="${RUNTIME_IMAGE%%/*}"; fi
                    echo "docker login ${HOST} (before build/push)"
                    printf '%s' "$REGISTRY_PASSWORD" | docker login "$HOST" --username "$REGISTRY_USER" --password-stdin >/dev/null

                    # set -u 下空变量会直接失败，必须给默认值
                    if [ -n "${IMAGE_PLATFORM:-}" ]; then
                      PLATFORM_ARGS="--platform ${IMAGE_PLATFORM}"
                      echo "build platform ${IMAGE_PLATFORM} image ${FULL_IMAGE} prebuilt=${need_prebuilt}"
                      # 跨架构需要 buildx；无 buildx 时退回 docker build --platform（需宿主已注册 binfmt）
                      if docker buildx version >/dev/null 2>&1; then
                        docker buildx build --network=host --load ${PLATFORM_ARGS} ${PROXY_ARGS} ${RUNTIME_IMAGE_ARGS} ${PREBUILT_ARGS} \\
                          -f "${DOCKERFILE_DIR}/Dockerfile" -t "${FULL_IMAGE}" .
                      else
                        docker build --network=host ${PLATFORM_ARGS} ${PROXY_ARGS} ${RUNTIME_IMAGE_ARGS} ${PREBUILT_ARGS} \\
                          -f "${DOCKERFILE_DIR}/Dockerfile" -t "${FULL_IMAGE}" .
                      fi
                    else
                      echo "docker build ${FULL_IMAGE}"
                      docker build --network=host ${PROXY_ARGS} ${RUNTIME_IMAGE_ARGS} ${PREBUILT_ARGS} \\
                        -f "${DOCKERFILE_DIR}/Dockerfile" -t "${FULL_IMAGE}" .
                    fi
                    echo "docker push ${FULL_IMAGE}"
                    docker push "${FULL_IMAGE}"'''

if old not in src:
    print("OLD NOT FOUND")
    idx = src.find("docker login ${HOST}")
    print("idx", idx)
    print(repr(src[idx-400:idx+500]) if idx >= 0 else "no login")
    sys.exit(1)

src2 = src.replace(old, new, 1)
sftp = c.open_sftp()
with sftp.file("/tmp/phpCdPipeline.groovy.cdlogin", "w") as f:
    f.write(src2)
sftp.close()

out, err = run(
    """
set -e
docker cp /tmp/phpCdPipeline.groovy.cdlogin jenkins:/tmp/phpCdPipeline.groovy.cdlogin
docker exec -u 0 jenkins bash -lc '
set -e
M=/var/jenkins_home/jenkins-library-mirror
cp /tmp/phpCdPipeline.groovy.cdlogin $M/vars/phpCdPipeline.groovy
cd $M
git add vars/phpCdPipeline.groovy
git -c user.email=ops@local -c user.name=ops commit -m "r18j: docker login before CD image build/push"
git log -1 --oneline
grep -n "before build/push" vars/phpCdPipeline.groovy
'
"""
)
print(out)
print(err[:400])
if "r18j" not in out:
    sys.exit(1)

HOST_INIT = "/home/hadoop/Projects/jenkins-deploy/init.groovy.d"
groovy = r'''
import jenkins.model.Jenkins
import hudson.model.*
def j = Jenkins.instance.getItemByFullName('moyoung-service/vega/vega-server')
j.doReload()
def params = [
  new StringParameterValue('BRANCH', 'main'),
  new BooleanParameterValue('VERIFY_ONLY', false),
  new StringParameterValue('TARGET', 'prod'),
]
def f = j.scheduleBuild2(0, new CauseAction(new Cause.UserIdCause('SYSTEM')), new ParametersAction(params))
println 'zz-prod52: ' + f
new File(Jenkins.instance.rootDir, 'zz-prod52.out').text = new Date().toString() + ' ' + f
'''
sftp = c.open_sftp()
with sftp.file(f"{HOST_INIT}/zz-prod52.groovy", "w") as f:
    f.write(groovy)
sftp.close()

run("docker restart jenkins", timeout=120)
for i in range(40):
    time.sleep(5)
    out, _ = run(
        "docker exec jenkins bash -lc "
        "'curl -s -o /dev/null -w %{http_code} http://127.0.0.1:8080/login || echo down'"
    )
    print(f"wait[{i}] {out.strip()}")
    if out.strip() in ("200", "403", "302"):
        time.sleep(12)
        break

run(f"rm -f {HOST_INIT}/zz-prod52.groovy")
out, _ = run(
    "docker exec jenkins bash -lc '"
    "cat /var/jenkins_home/zz-prod52.out 2>&1; "
    "ls -1 /var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds | grep -E \"^[0-9]+$\" | sort -n | tail -3'"
)
print("after:", out)
c.close()
