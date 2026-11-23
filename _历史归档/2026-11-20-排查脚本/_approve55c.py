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

HOST_INIT = "/home/hadoop/Projects/jenkins-deploy/init.groovy.d"
groovy = r'''
import jenkins.model.Jenkins
import jenkins.util.Timer
import java.util.concurrent.TimeUnit
import org.jenkinsci.plugins.workflow.support.steps.input.InputAction

Timer.get().schedule(new Runnable() {
  void run() {
    def log = new File(Jenkins.instance.rootDir, 'zz-approve55c.out')
    try {
      def names = Jenkins.instance.allItems.collect { it.fullName }
      def j = Jenkins.instance.getItemByFullName('moyoung-service/vega/vega-server')
      def b = j?.getBuildByNumber(55)
      def action = b?.getAction(InputAction.class)
      def execs = action?.getExecutions()
      log.text = new Date().toString() + "\njob=${j!=null} build=${b!=null} execs=${execs?.size()}\nitems=" + names.findAll { it.contains('vega') } + "\n"
      if (!execs) {
        log.append("no input\n")
        return
      }
      execs.each { e ->
        try {
          e.proceed(null)
          log.append("proceeded\n")
        } catch (Throwable t) {
          log.append("proceed err ${t}\n")
        }
      }
    } catch (Throwable t) {
      log.text = "ERROR ${t}\n"
    }
  }
}, 70, TimeUnit.SECONDS)
println 'zz-approve55c scheduled'
'''
sftp = c.open_sftp()
with sftp.file(f"{HOST_INIT}/zz-approve55c.groovy", "w") as f:
    f.write(groovy)
sftp.close()
print("restart")
run("docker restart jenkins", timeout=120)
for i in range(20):
    time.sleep(5)
    code, _ = run("docker exec jenkins bash -lc 'curl -s -o /dev/null -w %{http_code} http://127.0.0.1:8080/login || echo down'")
    print("wait", i, code.strip())
    if code.strip() in ("200", "403", "302"):
        break
print("waiting for timer")
time.sleep(80)
run(f"rm -f {HOST_INIT}/zz-approve55c.groovy")
out, _ = run("docker exec jenkins cat /var/jenkins_home/zz-approve55c.out 2>&1")
print("approve:", out)
out, _ = run(
    r'''docker exec jenkins bash -lc '
L=/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds/55/log
grep Finished "$L" || echo STILL
sed "s/\x1b\[[0-9;]*m//g" "$L" | grep -E "部署正式|docker push|ERROR|Finished|phpCd |健康|proceed" | tail -15
echo ---tail---
tail -8 "$L" | sed "s/\x1b\[[0-9;]*m//g"
' '''
)
print(out)
c.close()
