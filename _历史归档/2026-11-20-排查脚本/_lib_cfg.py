# -*- coding: utf-8 -*-
import sys
import paramiko

sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect(
    "10.0.30.155",
    username="kerr",
    password="hdfs@100.com",
    timeout=20,
    allow_agent=False,
    look_for_keys=False,
)
_, o, _ = c.exec_command(
    "docker exec jenkins cat /var/jenkins_home/org.jenkinsci.plugins.workflow.libs.GlobalLibraries.xml",
    timeout=30,
)
print(o.read().decode("utf-8", "replace")[:2500])
c.close()
