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
B=/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds
echo === recent ===
for n in $(ls -1 $B | grep -E "^[0-9]+$" | sort -n | tail -4); do
  r=$(grep -oP "(?<=<result>)[^<]+" $B/$n/build.xml | head -1)
  echo "#$n $r"
done
NB=$(ls -1 $B | grep -E "^[0-9]+$" | sort -n | tail -1)
echo NEWEST=$NB
L=$B/$NB/log
echo LINES=$(wc -l <$L)
echo ===== ERROR LINES =====
sed "s/\x1b\[[0-9;]*m//g" "$L" | grep -nE "error:|ERROR:|FAILED|Failure|Exception|not found|denied|non-zero|phpCd |Finished:|Ignition|returned a non-zero|fatal:" | grep -v "No syntax errors" | tail -40
'
''',
    timeout=60,
)
print(o.read().decode("utf-8", "replace"))
c.close()
