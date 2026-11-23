# -*- coding: utf-8 -*-
"""1) Confirm php-runtime:8.5-fpm-arm64 exists  2) Patch CI build to docker login first  3) Commit mirror  4) Retrigger."""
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

out, err = run(
    "docker pull moyoung-cn-guangzhou.cr.volces.com/service/php-runtime:8.5-fpm-arm64 2>&1 | tail -20",
    timeout=180,
)
print("pull on 155:\n", out)
print(err[:300])

M = "/data/volumes/jenkins/jenkins-library-mirror"
run(f"cp -a {M}/vars/phpCdPipeline.groovy {M}/vars/phpCdPipeline.groovy.bak-ci-login")

sftp = c.open_sftp()
with sftp.file(f"{M}/vars/phpCdPipeline.groovy", "r") as f:
    src = f.read().decode("utf-8")

marker = 'echo "CI 先构建运行镜像 ${ciImageTag}（验证与线上同环境）"'
idx = src.find(marker)
if idx < 0:
    print("marker not found")
    sys.exit(1)

# Find the withEnv block that follows materializeVegaDockerContext
start = src.find("materializeVegaDockerContext(dockerfileDir)", idx)
if start < 0:
    print("materialize not found")
    sys.exit(1)
# from materialize line through the closing of withEnv { }
# Locate: withEnv([ ... ]) { sh ''' ... ''' }
we = src.find("withEnv([", start)
if we < 0:
    print("withEnv not found")
    sys.exit(1)

# Find end of this withEnv block: after sh ''' ... ''' closing and }
# The sh uses triple-single-quotes
sh_start = src.find("sh '''", we)
if sh_start < 0:
    print("sh not found")
    sys.exit(1)
sh_body_start = sh_start + len("sh '''")
sh_end = src.find("'''", sh_body_start)
if sh_end < 0:
    print("sh end not found")
    sys.exit(1)
# after ''' there should be newline + spaces + }  (close withEnv)
close_withenv = src.find("}", sh_end + 3)
if close_withenv < 0:
    print("close withEnv not found")
    sys.exit(1)
end = close_withenv + 1

old_block = src[start:end]
print("OLD BLOCK HEAD:\n", old_block[:200])
print("OLD BLOCK TAIL:\n", old_block[-120:])

new_block = r"""materializeVegaDockerContext(dockerfileDir)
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
                                        docker build --network=host ${PLATFORM_ARGS} \
                                          --build-arg HTTP_PROXY="${HTTP_PROXY:-}" \
                                          --build-arg HTTPS_PROXY="${HTTPS_PROXY:-}" \
                                          --build-arg NO_PROXY="${NO_PROXY:-}" \
                                          ${RUNTIME_ARGS} \
                                          -f "${DOCKERFILE_DIR}/Dockerfile" \
                                          -t "${CI_IMAGE}" .
                                    '''
                                }
                            }"""

src2 = src[:start] + new_block + src[end:]
with sftp.file(f"{M}/vars/phpCdPipeline.groovy", "w") as f:
    f.write(src2)
sftp.close()
print("patched ok, delta", len(src2) - len(src))

out, err = run(
    f"""
set -e
cd {M}
git config --global --add safe.directory {M} || true
git status -sb
git add vars/phpCdPipeline.groovy
git -c user.email=kerr@local -c user.name=kerr commit -m "r18g: CI docker build login before pulling RUNTIME_IMAGE"
git log -1 --oneline
""",
    timeout=60,
)
print("commit:\n", out)
print(err[:800])
if "r18g" not in out:
    print("COMMIT FAILED")
    sys.exit(1)

HOST_INIT = "/home/hadoop/Projects/jenkins-deploy/init.groovy.d"
groovy = r"""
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
