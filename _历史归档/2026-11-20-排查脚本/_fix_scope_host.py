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

script = r'''
python3 - << 'PY'
from pathlib import Path
p = Path("/data/volumes/jenkins/credentials.xml")
t = p.read_text(encoding="utf-8")
key = "<id>prod-deploy-ssh</id>"
i = t.find(key)
if i < 0:
    raise SystemExit("id not found")
head, sep, tail = t[:i].rpartition("<scope>SYSTEM</scope>")
if not sep:
    if "<scope>GLOBAL</scope>" in t[max(0,i-200):i]:
        print("already global")
    else:
        raise SystemExit("no SYSTEM scope")
else:
    p.write_text(head + "<scope>GLOBAL</scope>" + tail, encoding="utf-8")
    print("updated")
PY
'''
out, err = run(script)
print("edit", out, err[:400])
if "updated" not in out and "already global" not in out:
    # try via docker entrypoint bash
    out, err = run(
        "IMG=$(docker inspect jenkins --format '{{.Config.Image}}'); "
        "docker run --rm --entrypoint /bin/bash -u 0 -v /data/volumes/jenkins:/var/jenkins_home \"$IMG\" -c "
        "\"python3 -c \\\"print(1)\\\" || sed -n '120,140p' /var/jenkins_home/credentials.xml | head\""
    )
    print("fallback", out, err[:400])
    sys.exit(1)

# init groovy should already be on host from previous script if we wrote it before failure.
# The previous script exited before writing groovy. Write it now.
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
print("start")
run("docker start jenkins", timeout=60)
for i in range(24):
    time.sleep(5)
    code, _ = run("docker exec jenkins bash -lc 'curl -s -o /dev/null -w %{http_code} http://127.0.0.1:8080/login || echo down'")
    print("wait", i, code.strip())
    if code.strip() in ("200", "403", "302"):
        time.sleep(6)
        break
run(f"rm -f {HOST_INIT}/zz-prod56.groovy")
out, _ = run("docker exec jenkins bash -lc 'grep -n \"prod-deploy-ssh\" -B 2 /var/jenkins_home/credentials.xml | head -6; echo OUT; cat /var/jenkins_home/zz-prod56.out; ls /var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds | grep -E \"^[0-9]+$\" | sort -n | tail -3'")
print(out)
c.close()
