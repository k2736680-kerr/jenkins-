# -*- coding: utf-8 -*-
import sys
import time
import paramiko

sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)

def snap():
    _, o, _ = c.exec_command(
        "docker exec jenkins bash -lc '"
        "L=/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds/51/log; "
        "X=/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds/51/build.xml; "
        "echo LINES=$(wc -l < $L); "
        "grep -E \"<result>|<duration>\" $X | grep -E \"result>|duration>\" | head -4; "
        "sed \"s/\\x1b\\[[0-9;]*m//g\" $L | grep -E \"VERIFY|skipTest|runtimeImage|seeded library|CI passed|Finished|ERROR|Ignition|审批|部署正式|Waiting for|input|Successfully tagged|push|compose\" | tail -30; "
        "echo ---tail---; tail -6 $L | sed \"s/\\x1b\\[[0-9;]*m//g\""
        "'",
        timeout=60,
    )
    return o.read().decode("utf-8", "replace")

print(snap())
c.close()
