# -*- coding: utf-8 -*-
import sys
import paramiko

sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)
_, o, _ = c.exec_command(
    r'''docker exec jenkins bash -lc '
L=/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds/49/log
# strip ansi, show from Step 10 to failure
sed "s/\x1b\[[0-9;]*m//g" "$L" | awk "
  /Step 10\\/22/ {p=1}
  p {print}
  /phpCd FAILED/ {exit}
" | head -120
'
''',
    timeout=60,
)
print(o.read().decode("utf-8", "replace"))
c.close()
