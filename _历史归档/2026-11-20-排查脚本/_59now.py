# -*- coding: utf-8 -*-
import sys, paramiko
sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)
_, o, _ = c.exec_command(
    r'''docker exec jenkins bash -lc '
B=/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds
NB=$(ls -1 $B | grep -E "^[0-9]+$" | sort -n | tail -1)
echo NEWEST=$NB
L=$B/$NB/log
echo LINES=$(wc -l <$L)
grep Finished "$L" || echo STILL
sed "s/\x1b\[[0-9;]*m//g" "$L" | grep -E "CI passed|docker push|digest:|ssh as|runc|ERROR|Finished|phpCd |健康|compose up|Permission denied|Created|Started" | tail -20
echo ---tail---
tail -5 "$L" | sed "s/\x1b\[[0-9;]*m//g"
' ''',
    timeout=30,
)
print(o.read().decode("utf-8", "replace"))
c.close()
