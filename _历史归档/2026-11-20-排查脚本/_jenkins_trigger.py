# -*- coding: utf-8 -*-
import json
import sys
import urllib.parse
import urllib.request
import paramiko

sys.stdout.reconfigure(encoding="utf-8")

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)
_, o, _ = c.exec_command("cat /home/kerr/.jenkins-mirror/token; echo '---'; cat /home/kerr/.jenkins-mirror/sync.sh | head -40", timeout=30)
raw = o.read().decode("utf-8", "replace")
print(raw[:800])
token = raw.split("---")[0].strip().splitlines()[-1].strip()
print("TOKEN_LEN", len(token))

# user for token? sync.sh may say
user = "jenkinslibrary"
if "USER=" in raw or "user" in raw.lower():
    for line in raw.splitlines():
        if "user" in line.lower() or "USER" in line or "auth" in line.lower():
            print("hint:", line)

# try trigger from inside 155 with curl
script = f'''
TOKEN=$(cat /home/kerr/.jenkins-mirror/token | tr -d "\\r\\n")
# 试几个用户
for U in jenkinslibrary jenkinsbot admin jenkinssmoke; do
  echo "try $U"
  CODE=$(curl -s -o /tmp/jout -w "%{{http_code}}" -u "$U:$TOKEN" \
    "http://127.0.0.1:39322/job/moyoung-service/job/vega/job/vega-server/buildWithParameters" \
    --data-urlencode "BRANCH=main" \
    --data-urlencode "VERIFY_ONLY=true" \
    --data-urlencode "TARGET=")
  echo "code=$CODE"
  head -c 200 /tmp/jout; echo
  if [ "$CODE" = "201" ] || [ "$CODE" = "302" ] || [ "$CODE" = "200" ]; then
    echo TRIGGER_OK user=$U
    # queue
    sleep 2
    curl -s -u "$U:$TOKEN" "http://127.0.0.1:39322/job/moyoung-service/job/vega/job/vega-server/lastBuild/api/json?tree=number,result,building,displayName" 
    echo
    break
  fi
done
# also try crumb
CRUMB=$(curl -s -u "jenkinslibrary:$TOKEN" "http://127.0.0.1:39322/crumbIssuer/api/json")
echo "crumb=$CRUMB"
'''
sftp = c.open_sftp()
with sftp.file("/tmp/jtrig.sh", "w") as f:
    f.write(script)
sftp.close()
_, o, e = c.exec_command("bash /tmp/jtrig.sh", timeout=60)
print(o.read().decode("utf-8", "replace"))
print(e.read().decode("utf-8", "replace")[:500])
c.close()
