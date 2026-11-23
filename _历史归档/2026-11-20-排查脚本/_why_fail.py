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
for n in $(ls -1 $B | grep -E "^[0-9]+$" | sort -n | tail -5); do
  r=$(grep -oP "(?<=<result>)[^<]+" $B/$n/build.xml | head -1)
  d=$(grep -oP "(?<=<displayName>)[^<]+" $B/$n/build.xml | head -1)
  echo "#$n result=$r name=$d"
done
NB=$(ls -1 $B | grep -E "^[0-9]+$" | sort -n | tail -1)
echo NEWEST=$NB
L=$B/$NB/log
echo LINES=$(wc -l <$L)
echo ---key---
sed "s/\x1b\[[0-9;]*m//g" "$L" | grep -iE "VERIFY|skipTest|seeded library|CI passed|Finished|ERROR|FAILED|Ignition|审批|部署正式|Waiting|input|Successfully|push|denied|timeout|Exception|returned exit|phpCd " | tail -50
echo ---fail context---
sed "s/\x1b\[[0-9;]*m//g" "$L" | awk "
  /error:|ERROR|FAILED|Exception|returned a non-zero|denied|timeout/ {p=1}
  p {print}
  /phpCd FAILED|Finished:/ {if(p){print; exit}}
" | tail -80
echo ---tail25---
tail -25 "$L" | sed "s/\x1b\[[0-9;]*m//g"
'
''',
    timeout=90,
)
print(o.read().decode("utf-8", "replace"))
c.close()
