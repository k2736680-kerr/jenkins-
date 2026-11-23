# -*- coding: utf-8 -*-
"""Fix CD image build: docker login before build/push; retrigger normal prod."""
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

# Read the CD build section around PREBUILT and docker login
out, _ = run(
    r"""docker exec jenkins bash -lc '
# show lines 600-720 of phpCdPipeline
sed -n "600,730p" /var/jenkins_home/jenkins-library-mirror/vars/phpCdPipeline.groovy
'"""
)
print(out)
c.close()
