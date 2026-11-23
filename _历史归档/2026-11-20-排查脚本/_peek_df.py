# -*- coding: utf-8 -*-
import sys
import paramiko

sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)
_, o, _ = c.exec_command(
    "docker exec jenkins bash -lc '"
    "echo === library app.Dockerfile ===; "
    "cat /var/jenkins_home/jenkins-library-mirror/resources/php/docker/8.5-fpm/Dockerfile 2>/dev/null || "
    "find /var/jenkins_home/jenkins-library-mirror -path \"*8.5-fpm/Dockerfile\" | head -5 | while read f; do echo FILE=$f; cat $f; done; "
    "echo === #49 dockerfile in workspace if any ===; "
    "W=/home/hadoop/jenkins-agent/work/workspace/moyoung-service/vega/vega-server; "
    "true"
    "'",
    timeout=30,
)
print(o.read().decode("utf-8", "replace")[:8000])

# also local 定稿
c.close()
