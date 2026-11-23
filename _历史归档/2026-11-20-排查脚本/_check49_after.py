# -*- coding: utf-8 -*-
import sys
import paramiko

sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)
_, o, _ = c.exec_command(
    "date '+%F %T'; docker exec jenkins bash -lc '"
    "L=/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds/49/log; "
    "X=/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds/49/build.xml; "
    "stat -c \"mtime=%y size=%s\" $L; "
    "grep -E \"<result>|<duration>|displayName\" $X | grep -E \"result>|duration>|displayName>\" | head -5; "
    "echo ---tail---; tail -20 $L | sed \"s/\\x1b\\[[0-9;]*m//g\"; "
    "echo ---fin---; grep Finished $L || echo NO_FINISHED; "
    "ls /var/jenkins_home/init.groovy.d/; "
    "ls /home/hadoop/Projects/jenkins-deploy/init.groovy.d/zz-* 2>&1'"
)
print(o.read().decode("utf-8", "replace"))
# cleanup leftover groovy if any
_, o, _ = c.exec_command(
    "rm -f /home/hadoop/Projects/jenkins-deploy/init.groovy.d/zz-abort49.groovy "
    "/home/hadoop/Projects/jenkins-deploy/init.groovy.d/zz-diag49.groovy 2>/dev/null; "
    "ls /home/hadoop/Projects/jenkins-deploy/init.groovy.d/zz-* 2>&1"
)
print("cleanup:", o.read().decode("utf-8", "replace"))
c.close()
