# -*- coding: utf-8 -*-
import sys
import paramiko

sys.stdout.reconfigure(encoding="utf-8")

script = r'''#!/bin/bash
set +e
CFG=/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/config.xml
echo "===== FULL inline Jenkinsfile ====="
# extract script CDATA / text between <script> and </script>
python3 - <<'PY'
import re
p="/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/config.xml"
t=open(p,encoding="utf-8",errors="replace").read()
m=re.search(r"<script>(.*?)</script>", t, re.S)
print(m.group(1) if m else "NO SCRIPT")
PY

echo
echo "===== build 46 failure snippet ====="
LOG=/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds/46/log
if [ -f "$LOG" ]; then
  grep -nE "ERROR|error|FAILURE|Exception|STAGE|phpCd|docker|VERIFY|Deploy|fatal|Runtime" "$LOG" | tail -60
  echo "---- last 40 lines ----"
  tail -40 "$LOG" | sed 's/\x1b\[[0-9;]*m//g'
fi

echo
echo "===== library mirror php resources ====="
LIB=/var/jenkins_home/jenkins-library-mirror
if [ -d "$LIB" ]; then
  cd "$LIB" && git log -1 --oneline && git status -sb | head -3
  ls vars/ | head -30
  ls resources/php/ 2>/dev/null | head -40
  echo "---- materialize / runtimeImage in groovy ----"
  grep -nE "materializeVega|runtimeImage|dockerfileDir|image-deploy|8\.5|supervisor|start-container" vars/phpCdPipeline.groovy 2>/dev/null | head -40
fi
'''

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)
sftp = c.open_sftp()
with sftp.file("/tmp/jf_probe2.sh", "w") as f:
    f.write(script)
sftp.close()
_, o, e = c.exec_command(
    "docker cp /tmp/jf_probe2.sh jenkins:/tmp/jf_probe2.sh && docker exec jenkins bash /tmp/jf_probe2.sh",
    timeout=120,
)
print(o.read().decode("utf-8", "replace"))
err = e.read().decode("utf-8", "replace")
if err.strip():
    print("STDERR:", err[:500])
c.close()
