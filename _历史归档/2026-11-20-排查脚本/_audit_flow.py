# -*- coding: utf-8 -*-
import sys
import paramiko

sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)
_, o, _ = c.exec_command(
    r'''docker exec jenkins bash -lc '
G=/var/jenkins_home/jenkins-library-mirror/vars/phpCdPipeline.groovy
echo === TARGET / VERIFY / when ===
grep -n "TARGET\|VERIFY_ONLY\|SKIP_DEPLOY\|CD_TRACK\|enableProd\|审批正式\|部署正式\|skipTest" "$G" | head -60
echo === PREBUILT in dockerfile ===
grep -n "PREBUILT" /var/jenkins_home/jenkins-library-mirror/resources/vega-server/docker/8.5-fpm/Dockerfile || echo NO_PREBUILT_IN_DOCKERFILE
echo === #52 finished? ===
L=/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds/52/log
grep Finished "$L" || echo STILL_RUNNING
stat -c "mtime=%y lines" "$L"; wc -l < "$L"
echo === job params defaults ===
python3 - <<"PY"
import re,html
t=open("/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/config.xml",encoding="utf-8").read()
# parameter names and defaults
for m in re.finditer(r"<name>([^<]+)</name>\s*(?:<description>.*?</description>\s*)?<defaultValue>([^<]*)</defaultValue>", t, re.S):
    print(m.group(1), "=", repr(m.group(2)[:80]))
print("--- skipTest in script ---")
s=html.unescape(re.search(r"<script>(.*?)</script>", t, re.S).group(1))
for line in s.splitlines():
    if any(k in line for k in ("skipTest","enableProd","TARGET","VERIFY")):
        print(line.strip())
PY
'
''',
    timeout=60,
)
print(o.read().decode("utf-8", "replace"))
c.close()
