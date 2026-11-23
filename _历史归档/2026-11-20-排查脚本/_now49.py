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
    "L=/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds/49/log; "
    "X=/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds/49/build.xml; "
    "echo LINES=$(wc -l < $L); "
    "grep -E \"<result>|<duration>|displayName\" $X | grep -E \"result>|duration>|displayName>\" | head -5; "
    "echo ---key---; "
    "sed \"s/\\x1b\\[[0-9;]*m//g\" $L | grep -E \"Running on|platform|composer|Step |CI passed|Finished|ERROR|Successfully|docker login|VERIFY\" | tail -40; "
    "echo ---tail---; "
    "tail -15 $L | sed \"s/\\x1b\\[[0-9;]*m//g\""
    "'",
    timeout=60,
)
print(o.read().decode("utf-8", "replace"))
c.close()
