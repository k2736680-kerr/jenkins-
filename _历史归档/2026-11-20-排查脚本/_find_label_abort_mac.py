# -*- coding: utf-8 -*-
import re
import html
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

out, _ = run(
    "docker exec jenkins grep -nE 'agent |label |deployLabel|buildLabel|nodeLabel|mac-arm|any\\{' "
    "/var/jenkins_home/jenkins-library-mirror/vars/phpCdPipeline.groovy | head -50"
)
print("pipeline labels:\n", out)

out, _ = run(
    "docker exec jenkins bash -lc '"
    "sed -n \"1,80p\" /var/jenkins_home/jenkins-library-mirror/vars/phpCdPipeline.groovy'"
)
print("head:\n", out[:2500])

# mac-arm64 online?
out, _ = run(
    "docker exec jenkins bash -lc '"
    "ls /var/jenkins_home/nodes/mac-arm64/; "
    "cat /var/jenkins_home/nodes/mac-arm64/config.xml | head -40; "
    "ls /var/jenkins_home/nodes/mac-arm64/workspace* 2>/dev/null | head; "
    "stat /var/jenkins_home/nodes/mac-arm64 2>/dev/null'"
)
print("mac node:\n", out[:2000])
c.close()
