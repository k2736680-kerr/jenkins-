# -*- coding: utf-8 -*-
"""Fix Ignition package:discover failure; commit mirror; leave ready for rebuild."""
import sys
import paramiko

sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)

def run(cmd, timeout=120):
    _, o, e = c.exec_command(cmd, timeout=timeout)
    return o.read().decode("utf-8", "replace"), e.read().decode("utf-8", "replace")

# Check what dockerignore looked like in #49 workspace remnant / library
out, _ = run(
    r'''docker exec jenkins bash -lc '
echo === library dockerignore ===
find /var/jenkins_home/jenkins-library-mirror -name ".dockerignore" | head -10
for f in $(find /var/jenkins_home/jenkins-library-mirror -name ".dockerignore" | head -5); do echo FILE=$f; cat $f; echo; done
echo === materialize dockerignore? ===
grep -n dockerignore /var/jenkins_home/jenkins-library-mirror/vars/*.groovy | head -20
'
'''
)
print(out[:4000])
c.close()
