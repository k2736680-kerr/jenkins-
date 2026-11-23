# -*- coding: utf-8 -*-
import sys
import time
import paramiko

sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)

def run(cmd, timeout=60):
    _, o, _ = c.exec_command(cmd, timeout=timeout)
    return o.read().decode("utf-8", "replace")

for i in range(60):
    out = run(
        "docker exec jenkins bash -lc '"
        "L=/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds/49/log; "
        "[ -f $L ] || { echo NOLOG; exit 0; }; "
        "echo LINES=$(wc -l < $L); "
        "sed \"s/\\x1b\\[[0-9;]*m//g\" $L | grep -E \"docker login|CI pull|8\\.5-fpm|guangzhou|pull access|denied|VERIFY|CI 先构建|CI passed|Finished|ERROR|FAILED|Successfully|Step [0-9]|runtimeImage|skipTest\" | head -50; "
        "echo ---tail---; tail -6 $L | sed \"s/\\x1b\\[[0-9;]*m//g\""
        "'"
    )
    print(f"===== poll {i} =====")
    print(out)
    if "Finished:" in out or "CI passed" in out:
        break
    if "pull access denied" in out and "Finished:" in out:
        break
    time.sleep(10)
c.close()
