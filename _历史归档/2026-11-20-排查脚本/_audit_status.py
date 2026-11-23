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
echo === builds ===
for n in $(ls -1 $B | grep -E "^[0-9]+$" | sort -n | tail -6); do
  r=$(grep -oP "(?<=<result>)[^<]+" $B/$n/build.xml | head -1)
  echo "#$n $r"
done
NB=$(ls -1 $B | grep -E "^[0-9]+$" | sort -n | tail -1)
echo NEWEST=$NB
L=$B/$NB/log
echo LINES=$(wc -l <$L)
stat -c "mtime=%y" $L
echo ---markers---
sed "s/\x1b\[[0-9;]*m//g" "$L" | grep -E "Started by|VERIFY|skipTest|runtimeImage|seeded library|CI passed|docker login|before build|pull access|Finished|ERROR|审批|部署正式|Successfully tagged|docker push|phpCd " | tail -40
echo ---tail---
tail -8 "$L" | sed "s/\x1b\[[0-9;]*m//g"
echo === lib head ===
cd /var/jenkins_home/jenkins-library-mirror && git log -6 --oneline
'
''',
    timeout=60,
)
print(o.read().decode("utf-8", "replace"))
c.close()
