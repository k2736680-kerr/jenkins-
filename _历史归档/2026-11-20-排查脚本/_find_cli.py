# -*- coding: utf-8 -*-
import sys, paramiko
sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)
_, o, e = c.exec_command(
    r'''docker exec jenkins bash -lc '
echo === sshd ===
grep -n "sshd\|CLI\|port" /var/jenkins_home/org.jenkinsci.main.modules.sshd.SSHD.xml 2>/dev/null | head
ls /var/jenkins_home/org.jenkinsci.main.modules.sshd.SSHD.xml 2>/dev/null
echo === admin token files ===
find /var/jenkins_home/users -name config.xml | while read f; do
  id=$(grep -m1 "<fullName>" "$f" | sed "s/<[^>]*>//g")
  echo "-- $id"
  grep -E "apiToken|passwordHash|<id>" "$f" | head -5
done | head -80
echo === listen ===
ss -lntp 2>/dev/null | head -20 || netstat -lntp 2>/dev/null | head -20
' ''',
    timeout=40,
)
print(o.read().decode("utf-8", "replace"))
print(e.read().decode("utf-8", "replace")[:400])
c.close()
