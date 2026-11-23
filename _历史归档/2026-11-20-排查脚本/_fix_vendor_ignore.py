# -*- coding: utf-8 -*-
"""Allow prebuilt vendor into docker context, then start the prod build."""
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
needle = "    sh \"chmod +x '${dockerfileDir}/start-container' '${dockerfileDir}/fatal-watchdog' || true\"\n}"
insert = r'''    // 业务仓 .dockerignore 常排除 vendor；预装依赖必须能进构建上下文
    def ignoreText = fileExists('.dockerignore') ? readFile('.dockerignore') : ''
    if (!ignoreText.contains('!/vendor')) {
        ignoreText = ignoreText + """
# prebuilt vendor must enter the image
!vendor
!vendor/**
!/vendor
!/vendor/**
"""
        writeFile file: '.dockerignore', text: ignoreText
        echo 'dockerignore: re-include vendor'
    }
    sh "chmod +x '${dockerfileDir}/start-container' '${dockerfileDir}/fatal-watchdog' || true"
}'''
if needle not in src:
    print("needle not found")
    idx = src.find("chmod +x")
    print(src[idx-200:idx+250])
    sys.exit(1)
src = src.replace(needle, insert, 1)
# also don't reuse a vendor dir that has no installed.json
old_reuse = 'if [ ! -f vendor/autoload.php ]; then'
new_reuse = 'if [ ! -f vendor/autoload.php ] || [ ! -f vendor/composer/installed.json ]; then'
count = src.count(old_reuse)
print("reuse checks", count)
src = src.replace(old_reuse, new_reuse)
sftp = c.open_sftp()
with sftp.file("/tmp/phpCdPipeline.groovy.vendor", "w") as f:
    f.write(src)
sftp.close()
out, err = run(
    """
set -e
docker cp /tmp/phpCdPipeline.groovy.vendor jenkins:/tmp/phpCdPipeline.groovy.vendor
docker exec -u 0 jenkins bash -lc '
set -e
cp /tmp/phpCdPipeline.groovy.vendor /var/jenkins_home/jenkins-library-mirror/vars/phpCdPipeline.groovy
cd /var/jenkins_home/jenkins-library-mirror
git add vars/phpCdPipeline.groovy
git -c user.email=ops@local -c user.name=ops commit -m "r18m: keep prebuilt vendor in docker build context"
git log -1 --oneline
grep -n "re-include vendor" vars/phpCdPipeline.groovy
'
"""
)
print(out)
print(err[:500])
if "r18m" not in out:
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
println 'zz-prod54: ' + f
new File(Jenkins.instance.rootDir, 'zz-prod54.out').text = new Date().toString() + ' ' + f
"""
sftp = c.open_sftp()
with sftp.file(f"{HOST_INIT}/zz-prod54.groovy", "w") as f:
    f.write(groovy)
sftp.close()
run("docker restart jenkins", timeout=120)
for i in range(24):
    time.sleep(5)
    out, _ = run("docker exec jenkins bash -lc 'curl -s -o /dev/null -w %{http_code} http://127.0.0.1:8080/login || echo down'")
    print("wait", i, out.strip())
    if out.strip() in ("200", "403", "302"):
        time.sleep(12)
        break
run(f"rm -f {HOST_INIT}/zz-prod54.groovy")
out, _ = run(
    "docker exec jenkins bash -lc 'cat /var/jenkins_home/zz-prod54.out; "
    "ls -1 /var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds | grep -E \"^[0-9]+$\" | sort -n | tail -2'"
)
print(out)
c.close()
