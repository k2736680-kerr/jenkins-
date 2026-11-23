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
    "docker exec jenkins grep -nE 'properties|VERIFY_ONLY|booleanParam|string\\(|parameters' "
    "/var/jenkins_home/jenkins-library-mirror/vars/phpCdPipeline.groovy | head -60",
    timeout=30,
)
print(o.read().decode("utf-8", "replace"))
_, o2, _ = c.exec_command(
    "docker exec jenkins sed -n '80,145p' /var/jenkins_home/jenkins-library-mirror/vars/phpCdPipeline.groovy",
    timeout=30,
)
print("==== 80-145 ====")
print(o2.read().decode("utf-8", "replace"))
c.close()
