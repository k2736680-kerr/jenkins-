# -*- coding: utf-8 -*-
import sys, paramiko
sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)
_, o, _ = c.exec_command(
    r'''docker exec jenkins bash -lc '
echo === library start ===
head -5 /var/jenkins_home/jenkins-library-mirror/resources/vega-server/docker/8.5-fpm/start-container
echo === file ===
file /var/jenkins_home/jenkins-library-mirror/resources/vega-server/docker/8.5-fpm/start-container
echo === od shebang ===
od -An -tx1 -N 40 /var/jenkins_home/jenkins-library-mirror/resources/vega-server/docker/8.5-fpm/start-container
' ''',
    timeout=20,
)
print(o.read().decode("utf-8", "replace"))
c.close()
