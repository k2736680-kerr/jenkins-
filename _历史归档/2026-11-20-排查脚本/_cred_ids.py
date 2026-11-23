# -*- coding: utf-8 -*-
import sys, paramiko
sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)
_, o, _ = c.exec_command(
    r'''docker exec jenkins bash -lc '
echo === global ids ===
grep -n "<id>" /var/jenkins_home/credentials.xml | head -40
echo === folder creds ===
find /var/jenkins_home/jobs -name credentials.xml | while read f; do
  echo "-- $f"
  grep -n "<id>" "$f"
done
echo === job script ssh ===
python3 - << "PY"
import re,html
t=open("/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/config.xml",encoding="utf-8").read()
s=html.unescape(re.search(r"<script>(.*?)</script>",t,re.S).group(1))
for line in s.splitlines():
    if "ssh" in line.lower() or "Ssh" in line or "prodHost" in line or "Credential" in line:
        print(line.strip())
PY
' ''',
    timeout=40,
)
print(o.read().decode("utf-8", "replace"))
c.close()
