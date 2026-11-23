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
    "ls -1 $B | grep -E \"^[0-9]+$\" | sort -n | tail -5; "
    "NB=$(ls -1 $B | grep -E \"^[0-9]+$\" | sort -n | tail -1); "
    "echo NEWEST=$NB; "
    "for n in $NB; do "
    "  echo ===== $n =====; "
    "  grep -E \"<result>|<duration>|displayName\" $B/$n/build.xml | grep -E \"result>|duration>|displayName>\" | head -6; "
    "  L=$B/$n/log; echo LINES=$(wc -l < $L); stat -c \"mtime=%y\" $L; "
    "  sed \"s/\\x1b\\[[0-9;]*m//g\" $L | grep -E \"Started by|VERIFY|seeded library|keep business|8\\.5-fpm|guangzhou|docker login|Ignition|package:discover|rm -f bootstrap|CI passed|Finished|ERROR|phpCd FAILED|runtimeImage|composer install|Step \" | tail -45; "
    "  echo ---tail---; tail -15 $L | sed \"s/\\x1b\\[[0-9;]*m//g\"; "
    "done"
    "'",
    timeout=60,
)
print(o.read().decode("utf-8", "replace"))
c.close()
