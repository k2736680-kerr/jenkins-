# -*- coding: utf-8 -*-
"""Trigger normal prod CD: BRANCH=main, VERIFY_ONLY=false, TARGET=prod."""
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
import hudson.model.*

def j = Jenkins.instance.getItemByFullName('moyoung-service/vega/vega-server')
j.doReload()
def params = [
  new StringParameterValue('BRANCH', 'main'),
  new BooleanParameterValue('VERIFY_ONLY', false),
  new StringParameterValue('TARGET', 'prod'),
]
def f = j.scheduleBuild2(0, new CauseAction(new Cause.UserIdCause('SYSTEM')), new ParametersAction(params))
def msg = "scheduled=${f} VERIFY_ONLY=false TARGET=prod"
println 'zz-prod-normal: ' + msg
new File(Jenkins.instance.rootDir, 'zz-prod-normal.out').text = new Date().toString() + ' ' + msg
'''
sftp = c.open_sftp()
with sftp.file(f"{HOST_INIT}/zz-prod-normal.groovy", "w") as f:
    f.write(groovy)
sftp.close()

print("restarting jenkins to schedule normal prod build...")
run("docker restart jenkins", timeout=120)
for i in range(40):
    time.sleep(5)
    out, _ = run(
        "docker exec jenkins bash -lc "
        "'curl -s -o /dev/null -w %{http_code} http://127.0.0.1:8080/login || echo down'"
    )
    print(f"wait[{i}] {out.strip()}")
    if out.strip() in ("200", "403", "302"):
        time.sleep(12)
        break

run(f"rm -f {HOST_INIT}/zz-prod-normal.groovy")
out, _ = run("docker exec jenkins cat /var/jenkins_home/zz-prod-normal.out 2>&1")
print("trigger:", out)

out, _ = run(
    "docker exec jenkins bash -lc '"
    "B=/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds; "
    "NB=$(ls -1 $B | grep -E \"^[0-9]+$\" | sort -n | tail -1); "
    "echo NEWEST=$NB; "
    "L=$B/$NB/log; "
    "sed \"s/\\x1b\\[[0-9;]*m//g\" $L | grep -E \"Started by|VERIFY|TARGET|skipTest|runtimeImage|8\\.5-fpm|CI 先构建|seeded library|Finished|ERROR|审批|部署正式\" | head -40; "
    "echo ---tail---; tail -8 $L | sed \"s/\\x1b\\[[0-9;]*m//g\""
    "'"
)
print(out)
c.close()
