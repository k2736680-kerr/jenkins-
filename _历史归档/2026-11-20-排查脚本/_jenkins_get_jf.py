# -*- coding: utf-8 -*-
import sys
import paramiko
import re

sys.stdout.reconfigure(encoding="utf-8")

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)
_, o, e = c.exec_command(
    "docker exec jenkins cat /var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/config.xml",
    timeout=60,
)
xml = o.read().decode("utf-8", "replace")
m = re.search(r"<script>(.*?)</script>", xml, re.S)
if not m:
    print("NO SCRIPT"); sys.exit(1)
script = m.group(1)
# unescape XML entities
script = (script.replace("&lt;", "<").replace("&gt;", ">")
          .replace("&amp;", "&").replace("&quot;", '"'))
print(script)
print("\n===== params =====")
for name in re.findall(r"<name>([^<]+)</name>", xml):
    if name in ("BRANCH", "TARGET", "VERIFY_ONLY", "BUILD_CAUSE") or "BRANCH" in name or "TARGET" in name or "VERIFY" in name:
        print("param:", name)
# all string params
print("--- all parameter names ---")
print(re.findall(r"<name>([A-Z_][^<]*)</name>", xml)[:40])

# library materialize details
_, o2, _ = c.exec_command(
    "docker exec jenkins sed -n '740,780p' /var/jenkins_home/jenkins-library-mirror/vars/phpCdPipeline.groovy",
    timeout=30,
)
print("\n===== materialize =====")
print(o2.read().decode())
_, o3, _ = c.exec_command(
    "docker exec jenkins ls -la /var/jenkins_home/jenkins-library-mirror/resources/vega-server/ 2>/dev/null; "
    "docker exec jenkins find /var/jenkins_home/jenkins-library-mirror/resources -maxdepth 3 -type d 2>/dev/null | head -40",
    timeout=30,
)
print(o3.read().decode())
c.close()
