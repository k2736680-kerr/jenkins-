# -*- coding: utf-8 -*-
import sys, paramiko
sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)
_, o, _ = c.exec_command("docker exec jenkins grep -n PROXY /var/jenkins_home/jenkins-library-mirror/vars/phpCdPipeline.groovy", timeout=20)
text = o.read().decode("utf-8", "replace")
print(text)
print("---repr---")
for line in text.splitlines():
    if "printf" in line:
        print(repr(line))
c.close()
