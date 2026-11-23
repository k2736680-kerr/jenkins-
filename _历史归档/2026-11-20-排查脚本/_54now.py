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
stat -c "mtime=%y" "$L"
grep Finished "$L" || echo STILL
echo ---key---
sed "s/\x1b\[[0-9;]*m//g" "$L" | grep -E "Successfully tagged|CI passed|phpCd |ERROR|Finished|package:discover|autoload|docker push|审批|部署正式|before build|pull access|Waiting|input|health|non-zero" | tail -30
echo ---tail---
tail -15 "$L" | sed "s/\x1b\[[0-9;]*m//g"
' ''',
    timeout=40,
)
print(o.read().decode("utf-8", "replace"))
c.close()
