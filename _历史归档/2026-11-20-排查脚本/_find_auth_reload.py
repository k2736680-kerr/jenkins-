# -*- coding: utf-8 -*-
import re
import sys
import paramiko

sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)

cmds = r'''
echo '=== authStrategy ==='
docker exec jenkins bash -lc 'grep -E "auth|security|useSecurity|authorization" /var/jenkins_home/config.xml | head -40'
echo '=== users ==='
docker exec jenkins bash -lc 'ls /var/jenkins_home/users'
echo '=== kerr user config snippet ==='
docker exec jenkins bash -lc 'find /var/jenkins_home/users -name config.xml | head -20'
echo '=== authToken in job? ==='
docker exec jenkins bash -lc 'grep -E "authToken|trigger|BuildAuthorization" /var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/config.xml | head -20'
echo '=== credentials ids ==='
docker exec jenkins bash -lc 'ls /var/jenkins_home/credentials.xml 2>/dev/null; grep -E "<id>|<username>|username=" /var/jenkins_home/credentials.xml 2>/dev/null | head -40'
echo '=== #47 progress ==='
docker exec jenkins bash -lc 'tail -c 800 /var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds/47/log | sed "s/\x1b\[[0-9;]*m//g"'
'''
_, o, e = c.exec_command(cmds, timeout=60)
print(o.read().decode("utf-8", "replace"))
print(e.read().decode("utf-8", "replace")[:400])
c.close()
