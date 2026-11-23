# -*- coding: utf-8 -*-
import sys
import paramiko

sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)
cmd = r'''
ls -d /home/kerr/jenkins-library-mirror 2>/dev/null
ls -d /home/kerr/*jenkins* 2>/dev/null
# file:// mirror used by Jenkins
grep -R "jenkins-library" /var/jenkins_home/org.jenkinsci.plugins.workflow.libs.GlobalLibraries.xml 2>/dev/null | head
docker exec jenkins bash -lc 'grep -R "remote\|file://" /var/jenkins_home/*.xml 2>/dev/null | grep -i library | head -20'
docker exec jenkins bash -lc 'cat /var/jenkins_home/org.jenkinsci.plugins.workflow.libs.GlobalLibraries.xml 2>/dev/null | head -80'
'''
_, o, e = c.exec_command(cmd, timeout=60)
print(o.read().decode("utf-8", "replace"))
print(e.read().decode("utf-8", "replace")[:400])

cmd2 = r'''
M=""
for d in /home/kerr/jenkins-library-mirror /home/kerr/.jenkins-mirror/jenkins-library /home/hadoop/jenkins-library-mirror; do
  if [ -f "$d/vars/phpCdPipeline.groovy" ]; then M=$d; break; fi
done
if [ -z "$M" ]; then
  M=$(find /home/kerr /data/volumes/jenkins -path '*/vars/phpCdPipeline.groovy' 2>/dev/null | head -1 | xargs dirname | xargs dirname)
fi
echo MIRROR=$M
sed -n '120,230p' "$M/vars/phpCdPipeline.groovy"
echo '===== login helper around 600-730 ====='
sed -n '600,740p' "$M/vars/phpCdPipeline.groovy"
'''
_, o, e = c.exec_command(cmd2, timeout=60)
print(o.read().decode("utf-8", "replace"))
c.close()
