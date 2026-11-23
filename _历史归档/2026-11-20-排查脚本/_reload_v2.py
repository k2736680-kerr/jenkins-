# -*- coding: utf-8 -*-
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

out, _ = run("docker inspect jenkins --format '{{json .Mounts}}'")
print("mounts:", out[:2000])

out, _ = run(
    "docker exec jenkins bash -lc '"
    "mount | grep jenkins_home; "
    "ls -ld /var/jenkins_home /var/jenkins_home/init.groovy.d /var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server; "
    "touch /var/jenkins_home/init.groovy.d/.wtest 2>&1; "
    "touch /var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/.wtest 2>&1; "
    "rm -f /var/jenkins_home/init.groovy.d/.wtest /var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/.wtest"
    "'"
)
print("writable?", out)

# #47 + disk script proof
out, _ = run(
    "docker exec jenkins bash -lc '"
    "B=/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server; "
    "echo ===47===; grep -E \"<result>|<duration>|displayName\" $B/builds/47/build.xml | head -10; "
    "tail -5 $B/builds/47/log | sed \"s/\\x1b\\[[0-9;]*m//g\"; "
    "echo ===disk script===; "
    "grep -E \"dockerfileDir|imageRepo|skipTest|runtimeImage|8\\.5\" $B/config.xml | head -10"
    "'"
)
print(out)
c.close()
