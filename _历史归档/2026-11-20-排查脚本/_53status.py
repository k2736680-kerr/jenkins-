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
for n in $(ls -1 $B | grep -E "^[0-9]+$" | sort -n | tail -3); do
  r=$(grep -oP "(?<=<result>)[^<]+" $B/$n/build.xml | head -1)
  echo "#$n xml_result=$r"
done
L=$B/53/log
if [ ! -f "$L" ]; then echo NO53; exit 0; fi
echo LINES=$(wc -l <$L)
stat -c "mtime=%y" "$L"
grep Finished "$L" || echo STILL
echo ---key---
sed "s/\x1b\[[0-9;]*m//g" "$L" | grep -E "Started by|r18l|cross-arch|prebuild|VERIFY|TARGET|skipTest|docker login|Finished|ERROR|CI passed" | head -30
echo ---tail---
tail -8 "$L" | sed "s/\x1b\[[0-9;]*m//g"
'
''',
    timeout=40,
)
print(o.read().decode("utf-8", "replace"))
c.close()
