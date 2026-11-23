# -*- coding: utf-8 -*-
import sys
import paramiko
import re

sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)

log = "/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds/47/log"
_, o, _ = c.exec_command(f"docker exec jenkins bash -lc 'test -f {log} && wc -l {log}; ls -la {log} 2>&1; cat {log}/../build.xml 2>/dev/null | head -40'", timeout=30)
print(o.read().decode("utf-8", "replace")[:2000])

_, o, _ = c.exec_command(
    f"docker exec jenkins bash -lc \"sed 's/\\x1b\\[[0-9;]*m//g' {log} | "
    f"grep -nE 'Finished:|ERROR|error:|FAILURE|SUCCESS|8\\.5-fpm|supervisor|RUNTIME_IMAGE|skipTest|VERIFY|runtimeImage|guangzhou|seeded library|keep business|Stage |docker build|phpCd |FATAL|Exception|platform' | head -80\"",
    timeout=60,
)
print("==== highlights ====")
print(o.read().decode("utf-8", "replace"))

_, o, _ = c.exec_command(
    f"docker exec jenkins bash -lc \"sed 's/\\x1b\\[[0-9;]*m//g' {log} | tail -80\"",
    timeout=60,
)
print("==== tail ====")
print(o.read().decode("utf-8", "replace"))
c.close()
