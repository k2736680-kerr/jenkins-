# -*- coding: utf-8 -*-
"""Abort stuck #49 via init.groovy; do NOT schedule mac builds."""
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

# check if still frozen
out, _ = run(
    "date '+%F %T'; docker exec jenkins bash -lc '"
    "L=/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds/49/log; "
    "stat -c \"mtime=%y size=%s\" $L; wc -l < $L; "
    "tail -3 $L | sed \"s/\\x1b\\[[0-9;]*m//g\"; grep Finished $L || echo NO_FINISHED'"
)
print(out)

HOST_INIT = "/home/hadoop/Projects/jenkins-deploy/init.groovy.d"
groovy = r'''
import jenkins.model.Jenkins
import hudson.model.*
def j = Jenkins.instance.getItemByFullName('moyoung-service/vega/vega-server')
def b = j.getBuildByNumber(49)
def msg = "building=${b?.isBuilding()} result=${b?.result} node=${b?.getBuiltOn()?.nodeName}"
println "zz-abort49: " + msg
if (b != null && b.isBuilding()) {
  b.getExecutor()?.interrupt(Result.ABORTED)
  println "zz-abort49: interrupted"
}
new File(Jenkins.instance.rootDir, 'zz-abort49.out').text = new Date().toString() + " " + msg
'''
sftp = c.open_sftp()
with sftp.file(f"{HOST_INIT}/zz-abort49.groovy", "w") as f:
    f.write(groovy)
sftp.close()

print("restarting jenkins to abort #49...")
run("docker restart jenkins", timeout=120)
for i in range(36):
    time.sleep(5)
    out, _ = run(
        "docker exec jenkins bash -lc "
        "'curl -s -o /dev/null -w %{http_code} http://127.0.0.1:8080/login || echo down'"
    )
    print(f"wait[{i}] {out.strip()}")
    if out.strip() in ("200", "403", "302"):
        time.sleep(10)
        break

run(f"rm -f {HOST_INIT}/zz-abort49.groovy")
out, _ = run("docker exec jenkins cat /var/jenkins_home/zz-abort49.out 2>&1")
print("abort out:", out)
out, _ = run(
    "docker exec jenkins bash -lc '"
    "grep -E \"Finished|<result>\" "
    "/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds/49/log "
    "/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds/49/build.xml 2>/dev/null | head -10'"
)
print("49:", out)
c.close()
