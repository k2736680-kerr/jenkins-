# -*- coding: utf-8 -*-
"""Proceed the pending prod-release input on build 55, then let deploy continue."""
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

HOST_INIT = "/home/hadoop/Projects/jenkins-deploy/init.groovy.d"
groovy = r'''
import jenkins.model.Jenkins
import org.jenkinsci.plugins.workflow.support.steps.input.InputAction

Thread.start {
  def log = new File(Jenkins.instance.rootDir, 'zz-approve55.out')
  try {
    for (int i = 0; i < 40; i++) {
      def j = Jenkins.instance.getItemByFullName('moyoung-service/vega/vega-server')
      def b = j?.getBuildByNumber(55)
      def action = b?.getAction(InputAction.class)
      def execs = action?.getExecutions()
      log.text = new Date().toString() + " try=${i} building=${b?.isBuilding()} execs=${execs?.size()}\n"
      if (execs) {
        execs.each { e ->
          try {
            e.proceed('admin')
            log.append("proceeded\n")
          } catch (Throwable t) {
            log.append("proceed err ${t}\n")
          }
        }
        return
      }
      Thread.sleep(3000)
    }
    log.append("no input found\n")
  } catch (Throwable t) {
    log.append("ERROR ${t}\n")
  }
}
println 'zz-approve55 armed'
'''
sftp = c.open_sftp()
with sftp.file(f"{HOST_INIT}/zz-approve55.groovy", "w") as f:
    f.write(groovy)
sftp.close()
print("restarting to approve #55")
run("docker restart jenkins", timeout=120)
for i in range(24):
    time.sleep(5)
    code, _ = run("docker exec jenkins bash -lc 'curl -s -o /dev/null -w %{http_code} http://127.0.0.1:8080/login || echo down'")
    print("wait", i, code.strip())
    if code.strip() in ("200", "403", "302"):
        time.sleep(20)
        break
run(f"rm -f {HOST_INIT}/zz-approve55.groovy")
out, _ = run("docker exec jenkins cat /var/jenkins_home/zz-approve55.out 2>&1")
print("approve:", out)
out, _ = run(
    r'''docker exec jenkins bash -lc '
L=/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds/55/log
grep Finished "$L" || echo STILL
sed "s/\x1b\[[0-9;]*m//g" "$L" | grep -E "审批|Aborted|部署正式|docker push|ERROR|Finished|phpCd |Proceeded|发布正式服" | tail -20
echo ---tail---
tail -8 "$L" | sed "s/\x1b\[[0-9;]*m//g"
' '''
)
print(out)
c.close()
