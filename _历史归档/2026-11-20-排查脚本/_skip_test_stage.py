# -*- coding: utf-8 -*-
"""Skip the prod-track test deploy when skipTestDeploy is set, then start the next build."""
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
old = """            stage('部署测试服') {
                when {
                    expression {
                        return env.SKIP_DEPLOY != 'true' &&
                            env.CD_VERIFY_OK == 'true' &&
                            env.CD_TRACK == 'prod'
                    }
                }"""
new = """            stage('部署测试服') {
                when {
                    expression {
                        return env.SKIP_DEPLOY != 'true' &&
                            env.CD_VERIFY_OK == 'true' &&
                            env.CD_TRACK == 'prod' &&
                            env.CD_SKIP_TEST != 'true'
                    }
                }"""
if old not in out:
    print("block not found")
    sys.exit(1)
src = out.replace(old, new, 1)
sftp = c.open_sftp()
with sftp.file("/tmp/phpCdPipeline.groovy.skiptest", "w") as f:
    f.write(src)
sftp.close()
out, err = run(
    """
set -e
docker cp /tmp/phpCdPipeline.groovy.skiptest jenkins:/tmp/phpCdPipeline.groovy.skiptest
docker exec -u 0 jenkins bash -lc '
set -e
cp /tmp/phpCdPipeline.groovy.skiptest /var/jenkins_home/jenkins-library-mirror/vars/phpCdPipeline.groovy
cd /var/jenkins_home/jenkins-library-mirror
git add vars/phpCdPipeline.groovy
git -c user.email=ops@local -c user.name=ops commit -m "r18n: skip test deploy stage when skipTestDeploy"
git log -1 --oneline
'
"""
)
print(out)
print(err[:300])
if "r18n" not in out:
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
println 'zz-prod55: ' + f
new File(Jenkins.instance.rootDir, 'zz-prod55.out').text = new Date().toString() + ' ' + f
"""
sftp = c.open_sftp()
with sftp.file(f"{HOST_INIT}/zz-prod55.groovy", "w") as f:
    f.write(groovy)
sftp.close()
run("docker restart jenkins", timeout=120)
for i in range(24):
    time.sleep(5)
    code, _ = run("docker exec jenkins bash -lc 'curl -s -o /dev/null -w %{http_code} http://127.0.0.1:8080/login || echo down'")
    print("wait", i, code.strip())
    if code.strip() in ("200", "403", "302"):
        time.sleep(12)
        break
run(f"rm -f {HOST_INIT}/zz-prod55.groovy")
out, _ = run(
    "docker exec jenkins bash -lc 'cat /var/jenkins_home/zz-prod55.out; "
    "ls -1 /var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds | grep -E \"^[0-9]+$\" | sort -n | tail -2'"
)
print(out)
c.close()
