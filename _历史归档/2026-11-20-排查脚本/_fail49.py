# -*- coding: utf-8 -*-
import sys
import paramiko

sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)
_, o, _ = c.exec_command(
    "docker exec jenkins bash -lc '"
    "B=/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds; "
    "NB=$(ls -1 $B | grep -E \"^[0-9]+$\" | sort -n | tail -1); "
    "echo NEWEST=$NB; "
    "for n in $NB 49; do "
    "  [ -d $B/$n ] || continue; "
    "  echo ===== $n =====; "
    "  grep -E \"<result>|<duration>|displayName\" $B/$n/build.xml | grep -E \"result>|duration>|displayName>\" | head -5; "
    "  L=$B/$n/log; "
    "  sed \"s/\\x1b\\[[0-9;]*m//g\" $L | grep -iE \"error|ERROR|FAILED|failure|denied|fatal|Finished|CI passed|phpCd FAILED|Exception|returned exit\" | tail -40; "
    "  echo ---tail40---; "
    "  tail -40 $L | sed \"s/\\x1b\\[[0-9;]*m//g\"; "
    "done"
    "'",
    timeout=60,
)
print(o.read().decode("utf-8", "replace"))
c.close()
