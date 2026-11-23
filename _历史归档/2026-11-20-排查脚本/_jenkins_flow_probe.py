# -*- coding: utf-8 -*-
"""探 Jenkins 上 vega-server 任务与共享库现状，为跑通流程做准备。"""
import json
import sys
import urllib.request
import base64
import paramiko

sys.stdout.reconfigure(encoding="utf-8")

JENKINS = "http://10.0.30.155:39322"
# 常见路径，探测几个
CANDIDATES = [
    "moyoung-service/job/vega/job/vega-server",
    "moyoung-service/job/vega/job/vega-server-ci",
    "moyoung-service/job/vega/job/vega-server-cd",
    "job/moyoung-service/job/vega/job/vega-server",
]


def jget(path, user="admin", password=None):
    # 先试无认证，再试从 155 上读
    url = f"{JENKINS}/{path}"
    req = urllib.request.Request(url)
    try:
        with urllib.request.urlopen(req, timeout=15) as r:
            return r.status, r.read()
    except Exception as e:
        return None, str(e).encode()


c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect(
    "10.0.30.155",
    username="kerr",
    password="hdfs@100.com",
    timeout=20,
    allow_agent=False,
    look_for_keys=False,
)

# 在 jenkins 容器里用 CLI / curl 探
script = r'''#!/bin/bash
set +e
echo "=== Jenkins up ==="
curl -s -m 5 -o /dev/null -w "http=%{http_code}\n" http://127.0.0.1:8080/login || \
curl -s -m 5 -o /dev/null -w "http=%{http_code}\n" http://10.0.30.155:39322/login

echo "=== find vega jobs ==="
# 从 Jenkins home 找 config
for d in /var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/*; do
  [ -d "$d" ] || continue
  echo "JOB $(basename "$d")"
  if [ -f "$d/config.xml" ]; then
    grep -E "<scriptPath>|<name>BRANCH|phpCdPipeline|definition|sandbox|script>" "$d/config.xml" 2>/dev/null | head -20
    echo "---"
  fi
done

echo "=== library HEAD ==="
ls /var/jenkins_home/workspace 2>/dev/null | head -5
# shared library checkout
find /var/jenkins_home -maxdepth 4 -type d -name 'jenkins-library*' 2>/dev/null | head -10
find /var/jenkins_home/caches -maxdepth 3 -type d 2>/dev/null | head -10

echo "=== last builds ==="
for d in /var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/*/builds; do
  job=$(echo "$d" | awk -F/ '{print $(NF-2)}')
  last=$(ls -1 "$d" 2>/dev/null | grep -E '^[0-9]+$' | sort -n | tail -1)
  echo "job=$job last=$last"
  if [ -n "$last" ] && [ -f "$d/$last/log" ]; then
    echo "  result=$(grep -E 'Finished:|RESULT' "$d/$last/log" 2>/dev/null | tail -3)"
    tail -5 "$d/$last/log" 2>/dev/null | sed 's/^/  /'
  fi
done
'''

# 在宿主机上 docker exec jenkins
sftp = c.open_sftp()
with sftp.file("/tmp/jf_probe.sh", "w") as f:
    f.write(script)
sftp.close()
_, o, e = c.exec_command(
    "docker cp /tmp/jf_probe.sh jenkins:/tmp/jf_probe.sh && docker exec jenkins bash /tmp/jf_probe.sh",
    timeout=120,
)
print(o.read().decode("utf-8", "replace"))
err = e.read().decode("utf-8", "replace")
if err.strip():
    print("STDERR:", err[:500])
c.close()
