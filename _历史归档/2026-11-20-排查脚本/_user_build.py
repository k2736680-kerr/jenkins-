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
    "L=$B/$NB/log; X=$B/$NB/build.xml; "
    "grep -E \"<result>|<duration>|displayName\" $X | grep -E \"result>|duration>|displayName>\" | head -5; "
    "echo LINES=$(wc -l < $L); "
    "stat -c \"mtime=%y\" $L; "
    "echo ---key---; "
    "sed \"s/\\x1b\\[[0-9;]*m//g\" $L | grep -E \"Started by|VERIFY|8\\.5-fpm|guangzhou|southeast|docker login|rm -f bootstrap|Ignition|package:discover|CI passed|Finished|ERROR|runtimeImage|skipTest|composer install|Step \" | tail -40; "
    "echo ---tail---; "
    "tail -12 $L | sed \"s/\\x1b\\[[0-9;]*m//g\""
    "'",
    timeout=60,
)
print(o.read().decode("utf-8", "replace"))
c.close()
