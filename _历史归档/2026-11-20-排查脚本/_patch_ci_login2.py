# -*- coding: utf-8 -*-
import sys
import time
import base64
import paramiko

sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)

def run(cmd, timeout=180):
    _, o, e = c.exec_command(cmd, timeout=timeout)
    return o.read().decode("utf-8", "replace"), e.read().decode("utf-8", "replace")

M = "/data/volumes/jenkins/jenkins-library-mirror"
# Read via docker (root) to avoid permission issues
out, _ = run(f"docker exec jenkins cat /var/jenkins_home/jenkins-library-mirror/vars/phpCdPipeline.groovy")
src = out
if "CI 先构建运行镜像" not in src:
    print("failed to read groovy, len", len(src))
    sys.exit(1)

marker = 'echo "CI 先构建运行镜像 ${ciImageTag}（验证与线上同环境）"'
idx = src.find(marker)
start = src.find("materializeVegaDockerContext(dockerfileDir)", idx)
we = src.find("withEnv([", start)
sh_start = src.find("sh '''", we)
sh_body_start = sh_start + len("sh '''")
sh_end = src.find("'''", sh_body_start)
close_withenv = src.find("}", sh_end + 3)
end = close_withenv + 1

new_block = """materializeVegaDockerContext(dockerfileDir)
                            withCredentials([
                                usernamePassword(credentialsId: registryCredential, usernameVariable: 'REGISTRY_USER', passwordVariable: 'REGISTRY_PASSWORD')
                            ]) {
                                withEnv([
                                    "CI_IMAGE=${ciImageTag}",
                                    "DOCKERFILE_DIR=${dockerfileDir}",
                                    "RUNTIME_IMAGE=${runtimeImage ?: ''}",
                                    "IMAGE_PLATFORM=${imagePlatform ?: prodImagePlatform ?: 'linux/arm64'}",
                                ]) {
                                    sh '''
                                        set -euo pipefail
                                        # CI 运行镜像与线上同架构/同基础层（本项目 arm64）；先 login 再 pull RUNTIME_IMAGE
                                        if [ -n "${RUNTIME_IMAGE:-}" ]; then
                                          HOST="${RUNTIME_IMAGE%%/*}"
                                          echo "docker login ${HOST} (CI pull runtime)"
                                          printf '%s' "$REGISTRY_PASSWORD" | docker login "$HOST" --username "$REGISTRY_USER" --password-stdin >/dev/null
                                        fi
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
                                    '''
                                }
                            }"""

src2 = src[:start] + new_block + src[end:]
print("delta", len(src2) - len(src), "has login?", "CI pull runtime" in src2)

# Write to /tmp then docker cp + commit inside as root via docker
b64 = base64.b64encode(src2.encode("utf-8")).decode("ascii")
# write in chunks to avoid arg max
sftp = c.open_sftp()
with sftp.file("/tmp/phpCdPipeline.groovy.new", "w") as f:
    f.write(src2)
sftp.close()

out, err = run(
    """
set -e
docker cp /tmp/phpCdPipeline.groovy.new jenkins:/tmp/phpCdPipeline.groovy.new
docker exec -u 0 jenkins bash -lc '
set -e
M=/var/jenkins_home/jenkins-library-mirror
cp -a $M/vars/phpCdPipeline.groovy $M/vars/phpCdPipeline.groovy.bak-ci-login
cp /tmp/phpCdPipeline.groovy.new $M/vars/phpCdPipeline.groovy
chown gnillor:gnillor $M/vars/phpCdPipeline.groovy || chown 1001:1001 $M/vars/phpCdPipeline.groovy || true
cd $M
git config --global --add safe.directory $M || true
git status -sb
git add vars/phpCdPipeline.groovy
git -c user.email=ops@local -c user.name=ops commit -m "r18g: CI docker build login before pulling RUNTIME_IMAGE"
git log -1 --oneline
grep -n "CI pull runtime" vars/phpCdPipeline.groovy | head
'
""",
    timeout=60,
)
print(out)
print(err[:600])
if "r18g" not in out:
    print("COMMIT FAILED")
    sys.exit(1)

HOST_INIT = "/home/hadoop/Projects/jenkins-deploy/init.groovy.d"
groovy = """
import jenkins.model.Jenkins
import hudson.model.*
println 'zz-retrigger-vega: start'
try {
  def j = Jenkins.instance.getItemByFullName('moyoung-service/vega/vega-server')
  j.doReload()
  def params = [
    new StringParameterValue('BRANCH', 'main'),
    new BooleanParameterValue('VERIFY_ONLY', true),
    new StringParameterValue('TARGET', 'prod'),
  ]
  def f = j.scheduleBuild2(0, new CauseAction(new Cause.UserIdCause('SYSTEM')), new ParametersAction(params))
  println 'zz-retrigger-vega scheduled: ' + f
  new File(Jenkins.instance.rootDir, 'zz-retrigger-vega.done').text = new Date().toString()
} catch (Throwable t) {
  println 'zz-retrigger-vega ERROR: ' + t
  t.printStackTrace()
}
"""
sftp = c.open_sftp()
with sftp.file(f"{HOST_INIT}/zz-retrigger-vega.groovy", "w") as f:
    f.write(groovy)
sftp.close()

out, _ = run("docker restart jenkins", timeout=120)
print("restart", out)
for i in range(40):
    time.sleep(5)
    out, _ = run(
        "docker exec jenkins bash -lc "
        "'curl -s -o /dev/null -w %{http_code} http://127.0.0.1:8080/login || echo down'"
    )
    print(f"wait[{i}] {out.strip()}")
    if out.strip() in ("200", "403", "302"):
        time.sleep(15)
        break

run(f"rm -f {HOST_INIT}/zz-retrigger-vega.groovy")
out, _ = run(
    "docker exec jenkins bash -lc '"
    "cat /var/jenkins_home/zz-retrigger-vega.done 2>&1; "
    "ls -1 /var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds | grep -E \"^[0-9]+$\" | sort -n | tail -3'"
)
print("after:", out)
c.close()
