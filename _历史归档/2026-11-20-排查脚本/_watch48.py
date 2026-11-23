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
    _, o, e = c.exec_command(cmd, timeout=timeout)
    return o.read().decode("utf-8", "replace")

for i in range(24):
    out = run(
        "docker exec jenkins bash -lc '"
        "L=/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds/48/log; "
        "echo LINES=$(wc -l < $L); "
        "sed \"s/\\x1b\\[[0-9;]*m//g\" $L | grep -E \"8\\.2-prod|8\\.5-fpm|guangzhou|southeast|CI 先构建|keep business|seeded library|VERIFY|Finished|ERROR|FAILED|runtimeImage|skipTest|TARGET|正式|docker build\" | head -40; "
        "echo ---tail---; "
        "tail -8 $L | sed \"s/\\x1b\\[[0-9;]*m//g\""
        "'"
    )
    print(f"===== poll {i} =====")
    print(out)
    if "8.5-fpm" in out or "8.2-prod" in out or "Finished:" in out or "ERROR" in out:
        # if we already see path marker, one more wait then break if build path confirmed
        if "8.5-fpm" in out or "8.2-prod" in out or "Finished:" in out:
            break
    time.sleep(8)

# also confirm groovy AFTER lines were applied — check done marker + in-memory via another groovy is hard;
# proof is in the build log path.
c.close()
