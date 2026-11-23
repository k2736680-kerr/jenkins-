# -*- coding: utf-8 -*-
"""CI image build: prebuild vendor on host when cross-compiling."""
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

out, _ = run("docker exec jenkins cat /var/jenkins_home/jenkins-library-mirror/vars/phpCdPipeline.groovy")
src = out
start = src.find("                                        set -euo pipefail\n                                        # CI 运行镜像")
if start < 0:
    print("start not found")
    sys.exit(1)
end = src.find("                                          -t \"${CI_IMAGE}\" .", start)
if end < 0:
    print("end not found")
    sys.exit(1)
end = src.find("\n", end)
shell = r'''                                        set -euo pipefail
                                        # CI 运行镜像与线上同架构/同基础层；先 login 再 pull RUNTIME_IMAGE
                                        if [ -n "${RUNTIME_IMAGE:-}" ]; then
                                          HOST="${RUNTIME_IMAGE%%/*}"
                                          echo "docker login ${HOST} (CI pull runtime)"
                                          printf '%s' "$REGISTRY_PASSWORD" | docker login "$HOST" --username "$REGISTRY_USER" --password-stdin >/dev/null
                                        fi
                                        PLATFORM_ARGS=""
                                        RUNTIME_ARGS=""
                                        PREBUILT_ARG="--build-arg PREBUILT_VENDOR=0"
                                        if [ -n "${IMAGE_PLATFORM:-}" ]; then PLATFORM_ARGS="--platform ${IMAGE_PLATFORM}"; fi
                                        if [ -n "${RUNTIME_IMAGE:-}" ]; then RUNTIME_ARGS="--build-arg RUNTIME_IMAGE=${RUNTIME_IMAGE}"; fi
                                        host_arch="$(uname -m)"
                                        need_prebuilt=0
                                        case "${IMAGE_PLATFORM:-}" in
                                          *arm64*|*aarch64*)
                                            case "${host_arch}" in aarch64|arm64) ;; *) need_prebuilt=1 ;; esac
                                            ;;
                                        esac
                                        if [ "${need_prebuilt}" = "1" ]; then
                                          if [ ! -f vendor/autoload.php ]; then
                                            echo "cross-arch: prebuild vendor on ${host_arch}"
                                            docker run --rm --network=host \
                                              -e HTTP_PROXY -e HTTPS_PROXY -e NO_PROXY \
                                              -e http_proxy="${HTTP_PROXY:-}" -e https_proxy="${HTTPS_PROXY:-}" -e no_proxy="${NO_PROXY:-}" \
                                              -e COMPOSER_ALLOW_SUPERUSER=1 \
                                              -e COMPOSER_PROCESS_TIMEOUT=900 \
                                              -v "$PWD":/app -w /app \
                                              docker.m.daocloud.io/library/composer:2 \
                                              bash -lc '
                                                set -euo pipefail
                                                composer config -g repos.packagist composer https://mirrors.aliyun.com/composer/
                                                composer config -g github-protocols https
                                                composer config -g process-timeout 900
                                                git config --global --add safe.directory /app || true
                                                composer install --no-interaction --prefer-dist --no-dev \
                                                  --optimize-autoloader --ignore-platform-reqs --no-progress
                                                test -f vendor/autoload.php
                                              '
                                          else
                                            echo "reuse existing vendor"
                                          fi
                                          PREBUILT_ARG="--build-arg PREBUILT_VENDOR=1"
                                        fi
                                        docker build --network=host ${PLATFORM_ARGS} \
                                          --build-arg HTTP_PROXY="${HTTP_PROXY:-}" \
                                          --build-arg HTTPS_PROXY="${HTTPS_PROXY:-}" \
                                          --build-arg NO_PROXY="${NO_PROXY:-}" \
                                          ${RUNTIME_ARGS} \
                                          ${PREBUILT_ARG} \
                                          -f "${DOCKERFILE_DIR}/Dockerfile" \
                                          -t "${CI_IMAGE}" .'''
src2 = src[:start] + shell + src[end:]
if "cross-arch: prebuild vendor" not in src2:
    print("inject failed")
    sys.exit(1)
sftp = c.open_sftp()
with sftp.file("/tmp/phpCdPipeline.groovy.cipre", "w") as f:
    f.write(src2)
sftp.close()
out, err = run(
    """
set -e
docker cp /tmp/phpCdPipeline.groovy.cipre jenkins:/tmp/phpCdPipeline.groovy.cipre
docker exec -u 0 jenkins bash -lc '
set -e
M=/var/jenkins_home/jenkins-library-mirror
cp /tmp/phpCdPipeline.groovy.cipre $M/vars/phpCdPipeline.groovy
cd $M
git add vars/phpCdPipeline.groovy
git -c user.email=ops@local -c user.name=ops commit -m "r18l: CI cross-build prebuilds vendor on host"
git log -1 --oneline
'
"""
)
print(out)
print(err[:400])
if "r18l" not in out:
    sys.exit(1)

HOST_INIT = "/home/hadoop/Projects/jenkins-deploy/init.groovy.d"
groovy = """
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
println 'zz-prod53: ' + f
new File(Jenkins.instance.rootDir, 'zz-prod53.out').text = new Date().toString() + ' ' + f
"""
sftp = c.open_sftp()
with sftp.file(f"{HOST_INIT}/zz-prod53.groovy", "w") as f:
    f.write(groovy)
sftp.close()
print("restart jenkins")
run("docker restart jenkins", timeout=120)
for i in range(30):
    time.sleep(5)
    out, _ = run("docker exec jenkins bash -lc 'curl -s -o /dev/null -w %{http_code} http://127.0.0.1:8080/login || echo down'")
    print("wait", i, out.strip())
    if out.strip() in ("200", "403", "302"):
        time.sleep(12)
        break
run(f"rm -f {HOST_INIT}/zz-prod53.groovy")
out, _ = run(
    "docker exec jenkins bash -lc 'cat /var/jenkins_home/zz-prod53.out 2>&1; "
    "ls -1 /var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds | grep -E \"^[0-9]+$\" | sort -n | tail -2'"
)
print(out)
c.close()
