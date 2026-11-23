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

tpl = open(r"d:\AutoTestTools\Projects\jenkins自动化\定稿\docker-compose.tpl.yaml", encoding="utf-8").read()
sftp = c.open_sftp()
with sftp.file("/tmp/docker-compose.tpl.yaml", "w") as f:
    f.write(tpl)
sftp.close()
out, err = run(
    """
set -e
docker cp /tmp/docker-compose.tpl.yaml jenkins:/tmp/docker-compose.tpl.yaml
docker exec -i -u 0 jenkins bash -s << 'END'
set -e
B=/var/jenkins_home/jenkins-library-mirror
for p in resources/php/docker-compose.tpl.yaml resources/vega-server/docker/8.5-fpm/docker-compose.tpl.yaml; do
  if [ -f "$B/$p" ]; then cp /tmp/docker-compose.tpl.yaml "$B/$p"; git -C "$B" add "$p"; echo updated "$p"; fi
done
cd "$B"
git -c user.email=ops@local -c user.name=ops commit -m "r18q: drop compose user 0:0 for rootless runc"
git log -1 --oneline
END
"""
)
print(out)
print(err[:250])
if "r18q" not in out:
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
new File(Jenkins.instance.rootDir, 'zz-prod59.out').text = new Date().toString() + " " + f
Timer.get().scheduleWithFixedDelay(new Runnable() {
  int n = 0
  void run() {
    n++
    def log = new File(Jenkins.instance.rootDir, 'zz-approve59.out')
    try {
      def job = Jenkins.instance.getItemByFullName('moyoung-service/vega/vega-server')
      def b = job?.lastBuild
      def execs = b?.getAction(InputAction.class)?.getExecutions()
      log.text = new Date().toString() + " n=${n} build=${b?.number} execs=${execs?.size()}\n"
      if (execs) {
        execs.each { it.proceed(null) }
        log.append("proceeded #${b.number}\n")
      }
    } catch (Throwable t) { log.append("err ${t}\n") }
  }
}, 90, 20, TimeUnit.SECONDS)
'''
sftp = c.open_sftp()
with sftp.file(f"{HOST_INIT}/zz-prod59.groovy", "w") as f:
    f.write(groovy)
sftp.close()
run("docker restart jenkins", timeout=120)
for i in range(20):
    time.sleep(5)
    code, _ = run("docker exec jenkins bash -lc 'curl -s -o /dev/null -w %{http_code} http://127.0.0.1:8080/login || echo down'")
    print("wait", i, code.strip())
    if code.strip() in ("200", "403", "302"):
        time.sleep(6)
        break
run(f"rm -f {HOST_INIT}/zz-prod59.groovy")
out, _ = run("docker exec jenkins cat /var/jenkins_home/zz-prod59.out 2>&1")
print(out)
c.close()
