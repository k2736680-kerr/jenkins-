# -*- coding: utf-8 -*-
import sys
import time
import paramiko

sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)

def once():
    _, o, _ = c.exec_command(
        "date '+%F %T'; docker exec jenkins bash -lc '"
        "L=/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds/49/log; "
        "stat -c \"mtime=%y size=%s lines\" $L; wc -l < $L; "
        "tail -3 $L | sed \"s/\\x1b\\[[0-9;]*m//g\"; "
        "grep Finished $L || true"
        "'",
        timeout=30,
    )
    return o.read().decode("utf-8", "replace")

print("=== t0 ===")
print(once())
time.sleep(20)
print("=== t+20s ===")
print(once())
time.sleep(40)
print("=== t+60s ===")
print(once())

# nodes with arm
_, o, _ = c.exec_command(
    "docker exec jenkins bash -lc '"
    "for d in /var/jenkins_home/nodes/*; do "
    "  n=$(basename $d); "
    "  lab=$(grep -oP \"(?<=<label>)[^<]+\" $d/config.xml 2>/dev/null || true); "
    "  echo \"$n | $lab\"; "
    "done'",
    timeout=30,
)
print("nodes:", o.read().decode("utf-8", "replace"))
c.close()
