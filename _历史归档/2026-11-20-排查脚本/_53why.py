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
L=/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds/53/log
sed "s/\x1b\[[0-9;]*m//g" "$L" | awk "
  /cross-arch|prebuild|docker run|composer|error|Error|ERROR|denied|Login Succeeded|unauthorized|exit code|\\+ set|\\+ echo|\\+ docker|\\+ if|\\+ case|\\+ host_arch|\\+ need_prebuilt|\\+ PREBUILT|vendor/ {print}
" | head -80
echo ===== around fail =====
sed "s/\x1b\[[0-9;]*m//g" "$L" | grep -n "exit code 255" | head
'
''',
    timeout=40,
)
text = o.read().decode("utf-8", "replace")
print(text)
c.close()
