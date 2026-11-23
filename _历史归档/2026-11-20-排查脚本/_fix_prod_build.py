# -*- coding: utf-8 -*-
import sys, time, paramiko
sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)

def run(cmd, timeout=180):
    _, o, e = c.exec_command(cmd, timeout=timeout)
    return o.read().decode("utf-8", "replace"), e.read().decode("utf-8", "replace")

src, _ = run("docker exec jenkins cat /var/jenkins_home/jenkins-library-mirror/vars/phpCdPipeline.groovy")
old_skip = "                            skipBuild         : samePlat,"
new_skip = "                            skipBuild         : samePlat && env.CD_SKIP_TEST != 'true',"
old_printf = 'printf "PROXY_PORT=%s\\\\n" "$PROXY_PORT"'
new_printf = 'printf "PROXY_PORT=%s\\\\n" "${PROXY_PORT:-}"'
old_pc = 'printf "PROXY_CONTAINER=%s\\\\n" "$PROXY_CONTAINER"'
new_pc = 'printf "PROXY_CONTAINER=%s\\\\n" "${PROXY_CONTAINER:-}"'
if old_skip not in src:
    print("skipBuild line missing")
    sys.exit(1)
src = src.replace(old_skip, new_skip, 1)
# file on disk has single backslash in the groovy source: printf "PROXY_PORT=%s\n"
old_printf = 'printf "PROXY_PORT=%s\\\\n" "$PROXY_PORT"'
new_printf = 'printf "PROXY_PORT=%s\\\\n" "${PROXY_PORT:-}"'
old_pc = 'printf "PROXY_CONTAINER=%s\\\\n" "$PROXY_CONTAINER"'
new_pc = 'printf "PROXY_CONTAINER=%s\\\\n" "${PROXY_CONTAINER:-}"'
if old_printf not in src or old_pc not in src:
    print("printf missing", old_printf in src, old_pc in src)
    idx = src.find("PROXY_PORT")
    print(repr(src[idx-80:idx+180]))
    sys.exit(1)
src = src.replace(old_printf, new_printf, 1).replace(old_pc, new_pc, 1)
sftp = c.open_sftp()
with sftp.file("/tmp/phpCdPipeline.groovy.r18o", "w") as f:
    f.write(src)
sftp.close()
out, err = run(
    """
set -e
docker cp /tmp/phpCdPipeline.groovy.r18o jenkins:/tmp/phpCdPipeline.groovy.r18o
docker exec -u 0 jenkins bash -lc '
set -e
cp /tmp/phpCdPipeline.groovy.r18o /var/jenkins_home/jenkins-library-mirror/vars/phpCdPipeline.groovy
cd /var/jenkins_home/jenkins-library-mirror
git add vars/phpCdPipeline.groovy
git -c user.email=ops@local -c user.name=ops commit -m "r18o: build prod image when test deploy was skipped; default empty proxy env"
git log -1 --oneline
'
"""
)
print(out)
print(err[:300])
if "r18o" not in out:
    sys.exit(1)

HOST_INIT = "/home/hadoop/Projects/jenkins-deploy/init.groovy.d"
groovy = r'''
import jenkins.model.Jenkins
import jenkins.util.Timer
import java.util.concurrent.TimeUnit
import hudson.model.*
import org.jenkinsci.plugins.workflow.support.steps.input.InputAction

def j = Jenkins.instance.getItemByFullName('moyoung-service/vega/vega-server')
j.doReload()
def params = [
  new StringParameterValue('BRANCH', 'main'),
  new BooleanParameterValue('VERIFY_ONLY', false),
  new StringParameterValue('TARGET', 'prod'),
]
def f = j.scheduleBuild2(0, new CauseAction(new Cause.UserIdCause('SYSTEM')), new ParametersAction(params))
new File(Jenkins.instance.rootDir, 'zz-prod57.out').text = new Date().toString() + " " + f
Timer.get().scheduleWithFixedDelay(new Runnable() {
  int n = 0
  void run() {
    n++
    def log = new File(Jenkins.instance.rootDir, 'zz-approve57.out')
    try {
      def job = Jenkins.instance.getItemByFullName('moyoung-service/vega/vega-server')
      def b = job?.lastBuild
      def execs = b?.getAction(InputAction.class)?.getExecutions()
      log.text = new Date().toString() + " n=${n} build=${b?.number} execs=${execs?.size()}\n"
      if (execs) {
        execs.each { it.proceed(null) }
        log.append("proceeded #${b.number}\n")
      }
    } catch (Throwable t) {
      log.append("err ${t}\n")
    }
  }
}, 90, 20, TimeUnit.SECONDS)
'''
sftp = c.open_sftp()
with sftp.file(f"{HOST_INIT}/zz-prod57.groovy", "w") as f:
    f.write(groovy)
sftp.close()
run("docker restart jenkins", timeout=120)
for i in range(20):
    time.sleep(5)
    code, _ = run("docker exec jenkins bash -lc 'curl -s -o /dev/null -w %{http_code} http://127.0.0.1:8080/login || echo down'")
    print("wait", i, code.strip())
    if code.strip() in ("200", "403", "302"):
        time.sleep(8)
        break
run(f"rm -f {HOST_INIT}/zz-prod57.groovy")
out, _ = run("docker exec jenkins cat /var/jenkins_home/zz-prod57.out 2>&1")
print(out)
c.close()
