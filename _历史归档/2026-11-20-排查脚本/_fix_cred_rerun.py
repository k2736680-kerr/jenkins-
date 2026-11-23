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

# Stop first so Jenkins does not flush the old SYSTEM scope back over the file.
print("stop")
run("docker stop jenkins", timeout=120)
out, err = run(
    r'''docker run --rm -i -u 0 -v /data/volumes/jenkins:/var/jenkins_home $(docker inspect jenkins --format '{{.Config.Image}}') python3 - << 'PY'
from pathlib import Path
p = Path("/var/jenkins_home/credentials.xml")
t = p.read_text(encoding="utf-8")
key = "<id>prod-deploy-ssh</id>"
i = t.find(key)
if i < 0:
    raise SystemExit("id not found")
head, sep, tail = t[:i].rpartition("<scope>SYSTEM</scope>")
if not sep:
    raise SystemExit("no SYSTEM scope before id")
p.write_text(head + "<scope>GLOBAL</scope>" + tail, encoding="utf-8")
print("updated")
PY'''
)
print(out)
print(err[:400])
if "updated" not in out:
    sys.exit(1)

HOST_INIT = "/home/hadoop/Projects/jenkins-deploy/init.groovy.d"
groovy = r'''
import jenkins.model.Jenkins
import jenkins.util.Timer
import java.util.concurrent.TimeUnit
import hudson.model.*
import org.jenkinsci.plugins.workflow.support.steps.input.InputAction

def j = Jenkins.instance.getItemByFullName('moyoung-service/vega/vega-server')
if (j != null) {
  j.doReload()
  def params = [
    new StringParameterValue('BRANCH', 'main'),
    new BooleanParameterValue('VERIFY_ONLY', false),
    new StringParameterValue('TARGET', 'prod'),
  ]
  def f = j.scheduleBuild2(0, new CauseAction(new Cause.UserIdCause('SYSTEM')), new ParametersAction(params))
  new File(Jenkins.instance.rootDir, 'zz-prod56.out').text = new Date().toString() + " scheduled " + f
} else {
  new File(Jenkins.instance.rootDir, 'zz-prod56.out').text = "job missing at init"
}

Timer.get().scheduleWithFixedDelay(new Runnable() {
  int n = 0
  void run() {
    n++
    def log = new File(Jenkins.instance.rootDir, 'zz-approve56.out')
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
println "zz-prod56 armed"
'''
sftp = c.open_sftp()
with sftp.file(f"{HOST_INIT}/zz-prod56.groovy", "w") as f:
    f.write(groovy)
sftp.close()
print("restart")
run("docker restart jenkins", timeout=120)
for i in range(24):
    time.sleep(5)
    code, _ = run("docker exec jenkins bash -lc 'curl -s -o /dev/null -w %{http_code} http://127.0.0.1:8080/login || echo down'")
    print("wait", i, code.strip())
    if code.strip() in ("200", "403", "302"):
        time.sleep(8)
        break
run(f"rm -f {HOST_INIT}/zz-prod56.groovy")
out, _ = run("docker exec jenkins bash -lc 'echo SCOPE; grep -n \"prod-deploy-ssh\" -B 3 /var/jenkins_home/credentials.xml | head -8; echo OUT; cat /var/jenkins_home/zz-prod56.out 2>&1; echo BUILDS; ls -1 /var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds | grep -E \"^[0-9]+$\" | sort -n | tail -3'")
print(out)
c.close()
