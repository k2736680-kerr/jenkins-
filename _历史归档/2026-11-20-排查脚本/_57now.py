# -*- coding: utf-8 -*-
import sys, paramiko
sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)
_, o, _ = c.exec_command(
    r'''docker exec jenkins bash -lc '
echo APPROVE; cat /var/jenkins_home/zz-approve57.out 2>/dev/null
B=/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds
NB=$(ls -1 $B | grep -E "^[0-9]+$" | sort -n | tail -1)
echo NEWEST=$NB
L=$B/$NB/log
echo LINES=$(wc -l <$L)
stat -c "mtime=%y" "$L"
grep Finished "$L" || echo STILL
sed "s/\x1b\[[0-9;]*m//g" "$L" | grep -E "CI passed|skipBuild|docker push|Successfully tagged|部署正式|ERROR|Finished|phpCd |parameter not set|健康|ssh as|proceeded|审批" | tail -25
echo ---tail---
tail -6 "$L" | sed "s/\x1b\[[0-9;]*m//g"
' ''',
    timeout=40,
)
print(o.read().decode("utf-8", "replace"))
c.close()
