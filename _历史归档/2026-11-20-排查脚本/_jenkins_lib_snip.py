# -*- coding: utf-8 -*-
import sys
import paramiko

sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)

cmds = [
    # params / verify / deploy gates
    "docker exec jenkins grep -nE 'VERIFY_ONLY|TARGET|CD_TRACK|enableProd|testDeploy|runtimeImage|RUNTIME_IMAGE|imagePlatform|prodImagePlatform|imageRepo|REGISTRY' /var/jenkins_home/jenkins-library-mirror/vars/phpCdPipeline.groovy | head -80",
    # docker build section
    "docker exec jenkins sed -n '560,680p' /var/jenkins_home/jenkins-library-mirror/vars/phpCdPipeline.groovy",
    # how to trigger build - crumb + user
    "docker exec jenkins ls /var/jenkins_home/users 2>/dev/null | head",
    "docker exec jenkins cat /var/jenkins_home/secrets/initialAdminPassword 2>/dev/null | head -1",
]
for cmd in cmds:
    print("\n#####", cmd[:80], "#####")
    _, o, e = c.exec_command(cmd, timeout=60)
    print(o.read().decode("utf-8", "replace")[:5000])
c.close()
