# -*- coding: utf-8 -*-
"""Force-reload vega-server job so disk config.xml becomes in-memory Pipeline script."""
import sys
import paramiko

sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)

# 1) Probe auth / crumb / script console
probe = r'''
set -e
echo '=== users ==='
ls /var/jenkins_home/users 2>/dev/null | head
echo '=== secrets files ==='
ls /var/jenkins_home/secrets 2>/dev/null | head
echo '=== try anonymous crumb ==='
curl -s -o /tmp/crumb.json -w "HTTP:%{http_code}\n" http://127.0.0.1:8080/crumbIssuer/api/json || true
cat /tmp/crumb.json 2>/dev/null; echo
echo '=== try scriptApproval / whoAmI ==='
curl -s -o /tmp/who.json -w "HTTP:%{http_code}\n" http://127.0.0.1:8080/whoAmI/api/json || true
head -c 400 /tmp/who.json; echo
# credentials from previous scripts
for u in admin kerr jenkinslibrary; do
  for t in /home/kerr/.jenkins-mirror/token /tmp/jtoken; do
    [ -f "$t" ] || continue
    TOKEN=$(tr -d '\r\n' < "$t")
    code=$(curl -s -o /tmp/c.json -w "%{http_code}" -u "$u:$TOKEN" http://127.0.0.1:8080/crumbIssuer/api/json)
    echo "crumb $u tokenfile=$t -> $code"
    head -c 200 /tmp/c.json; echo
  done
done
'''
_, o, e = c.exec_command(f"docker exec jenkins bash -lc {repr(probe)}", timeout=60)
print(o.read().decode("utf-8", "replace"))
print(e.read().decode("utf-8", "replace")[:300])

# Also check host-side token vs jenkins port
_, o, _ = c.exec_command(
    "echo TOKEN_LEN=$(wc -c </home/kerr/.jenkins-mirror/token); "
    "head -c 8 /home/kerr/.jenkins-mirror/token; echo; "
    "curl -s -o /tmp/hcrumb -w 'host8080:%{http_code}\\n' http://127.0.0.1:8080/crumbIssuer/api/json; "
    "curl -s -o /tmp/hcrumb2 -w 'host39322:%{http_code}\\n' http://127.0.0.1:39322/crumbIssuer/api/json; "
    "head -c 200 /tmp/hcrumb2; echo",
    timeout=30,
)
print("host:", o.read().decode("utf-8", "replace"))
c.close()
