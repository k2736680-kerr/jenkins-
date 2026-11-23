# -*- coding: utf-8 -*-
import sys
import paramiko
sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)
_, o, _ = c.exec_command(
    "docker exec jenkins sed -n '320,380p' /var/jenkins_home/jenkins-library-mirror/vars/phpCdPipeline.groovy",
    timeout=30,
)
print(o.read().decode())
_, o2, _ = c.exec_command(
    "docker exec jenkins sed -n '580,650p' /var/jenkins_home/jenkins-library-mirror/vars/phpCdPipeline.groovy",
    timeout=30,
)
print("==== build cmd ====")
print(o2.read().decode())
# parameters defined by pipeline
_, o3, _ = c.exec_command(
    "docker exec jenkins grep -nE 'properties|string\\(|booleanParam|VERIFY_ONLY|TARGET|parameters' /var/jenkins_home/jenkins-library-mirror/vars/phpCdPipeline.groovy | head -40",
    timeout=30,
)
print("==== params def ====")
print(o3.read().decode())
c.close()
