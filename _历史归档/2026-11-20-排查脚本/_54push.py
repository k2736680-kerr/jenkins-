# -*- coding: utf-8 -*-
import sys, paramiko
sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)
_, o, _ = c.exec_command(
    r'''docker exec jenkins bash -lc '
L=/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds/54/log
sed "s/\x1b\[[0-9;]*m//g" "$L" | awk "
  /docker push|Successfully tagged|denied|error|Error|unauthorized|exit status|toomanyrequests|EOF|timeout|failed to|exit code/ {p=1}
  p {print}
" | grep -v "Waiting" | tail -60
' ''',
    timeout=40,
)
print(o.read().decode("utf-8", "replace"))
c.close()
