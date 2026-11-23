# -*- coding: utf-8 -*-
import sys
import paramiko

sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)
_, o, e = c.exec_command(
    r'''docker exec jenkins bash -lc '
B=/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds
echo === recent ===
for n in $(ls -1 $B | grep -E "^[0-9]+$" | sort -n | tail -8); do
  r=$(grep -oP "(?<=<result>)[^<]+" $B/$n/build.xml | head -1)
  echo "#$n $r"
done
NB=$(ls -1 $B | grep -E "^[0-9]+$" | sort -n | tail -1)
echo NEWEST=$NB
L=$B/$NB/log
grep Finished "$L" || echo STILL
sed "s/\x1b\[[0-9;]*m//g" "$L" | grep -E "CI passed|phpCd |Finished|ERROR|runc|健康|health|200|compose up" | tail -15
' 
echo === health ===
curl -s -o /dev/null -w "login:%{http_code}\n" --connect-timeout 8 http://10.0.10.14:19999/admin/auth/login || echo curl_fail
''',
    timeout=40,
)
print(o.read().decode("utf-8", "replace"))
print(e.read().decode("utf-8", "replace")[:400])
c.close()
