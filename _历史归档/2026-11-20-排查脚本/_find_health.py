# -*- coding: utf-8 -*-
import sys, paramiko
sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)
_, o, _ = c.exec_command(
    r'''docker exec jenkins bash -lc '
grep -n "HEALTH_HOST\|PUBLISH_PORT\|printf IMAGE" /var/jenkins_home/jenkins-library-mirror/vars/phpCdPipeline.groovy | head -40
echo ===== context =====
# show 40 lines around first printf IMAGE in groovy
python3 - << "PY"
p=open("/var/jenkins_home/jenkins-library-mirror/vars/phpCdPipeline.groovy",encoding="utf-8").read().splitlines()
for i,l in enumerate(p,1):
    if "HEALTH_HOST" in l or "printf IMAGE" in l or "printf PUBLISH_PORT" in l:
        print(f"{i}:{l}")
PY
' ''',
    timeout=30,
)
print(o.read().decode("utf-8", "replace"))
c.close()
