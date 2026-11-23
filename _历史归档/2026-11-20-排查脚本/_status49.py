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
    "echo === builds ===; ls -1 $B | grep -E \"^[0-9]+$\" | sort -n | tail -5; "
    "for n in 47 48 49 50; do "
    "  [ -d $B/$n ] || continue; "
    "  echo --- $n ---; "
    "  grep -E \"<result>|<duration>|displayName\" $B/$n/build.xml 2>/dev/null | grep -E \"result>|duration>|displayName>\" | head -5; "
    "  L=$B/$n/log; [ -f $L ] || continue; "
    "  echo LINES=$(wc -l < $L); "
    "  sed \"s/\\x1b\\[[0-9;]*m//g\" $L | grep -E \"Started by|docker login|CI pull|8\\.5-fpm|8\\.2-prod|guangzhou|southeast|pull access|denied|VERIFY|CI 先构建|CI passed|Finished|ERROR|FAILED|Successfully tagged|runtimeImage|skipTest\" | head -35; "
    "done"
    "'",
    timeout=60,
)
print(o.read().decode("utf-8", "replace"))
c.close()
