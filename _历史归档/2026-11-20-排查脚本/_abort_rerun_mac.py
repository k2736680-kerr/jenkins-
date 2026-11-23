# -*- coding: utf-8 -*-
"""Abort stuck #49, point prod/CI build agent to mac-arm64, retrigger VERIFY_ONLY."""
import sys
import time
import paramiko

sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)

def run(cmd, timeout=180):
    _, o, e = c.exec_command(cmd, timeout=timeout)
    return o.read().decode("utf-8", "replace"), e.read().decode("utf-8", "replace")

# Inspect current Jenkinsfile on disk for agent labels
out, _ = run(
    "docker exec jenkins bash -lc '"
    "grep -nE \"agent|label|deployLabel|buildLabel|mac|imagePlatform|prodImage\" "
    "/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/config.xml | head -40'"
)
print("job labels:\n", out)

out, _ = run(
    r'''
docker exec jenkins bash -lc '
# extract script snippet
python3 - <<"PY"
import re, html
p="/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/config.xml"
t=open(p,encoding="utf-8").read()
m=re.search(r"<script>(.*?)</script>", t, re.S)
if not m:
    print("no script"); raise SystemExit
s=html.unescape(m.group(1))
for i,line in enumerate(s.splitlines(),1):
    if any(k in line for k in ("label","agent","deployLabel","buildLabel","mac","imagePlatform","prodImage","phpCdPipeline")):
        print(f"{i}:{line}")
PY
'
'''
)
print("jf:\n", out)
c.close()
