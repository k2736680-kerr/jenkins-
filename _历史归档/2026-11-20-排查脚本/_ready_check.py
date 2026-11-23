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
    "cd /var/jenkins_home/jenkins-library-mirror; "
    "git log -3 --oneline; "
    "echo ---; "
    "grep -n \"rm -f bootstrap/cache\\|seeded library (force)\" "
    "resources/vega-server/docker/8.5-fpm/Dockerfile vars/phpCdPipeline.groovy | head -10; "
    "echo ---builds---; "
    "ls -1 /var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds | grep -E \"^[0-9]+$\" | sort -n | tail -3"
    "'",
    timeout=30,
)
print(o.read().decode("utf-8", "replace"))
c.close()
