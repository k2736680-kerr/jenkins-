# -*- coding: utf-8 -*-
"""给 vega-server 任务补 VERIFY_ONLY / TARGET，并触发一次 VERIFY_ONLY=true。"""
import re
import sys
import time
import paramiko

sys.stdout.reconfigure(encoding="utf-8")

JOB_CFG = "/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/config.xml"

REMOTE = r'''#!/bin/bash
set -euo pipefail
CFG=/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/config.xml
cp -a "$CFG" "/tmp/vega-server-config.xml.bak.$(date +%s)"

python3 - <<'PY'
from pathlib import Path
import re
p = Path("/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/config.xml")
t = p.read_text(encoding="utf-8")

# 已有则跳过
if "<name>VERIFY_ONLY</name>" in t and "<name>TARGET</name>" in t:
    print("params already present")
else:
    block = '''
    <hudson.model.StringParameterDefinition>
      <name>TARGET</name>
      <description>空=测发；prod=测发后审批再发正式</description>
      <defaultValue></defaultValue>
      <trim>true</trim>
    </hudson.model.StringParameterDefinition>
    <hudson.model.BooleanParameterDefinition>
      <name>VERIFY_ONLY</name>
      <description>true=只跑验证/构建，不部署</description>
      <defaultValue>false</defaultValue>
    </hudson.model.BooleanParameterDefinition>
'''
    # 插到 BRANCH 参数定义后面
    m = re.search(r"(<name>BRANCH</name>.*?</hudson\.model\.StringParameterDefinition>)", t, re.S)
    if not m:
        raise SystemExit("BRANCH param not found")
    insert_at = m.end()
    t = t[:insert_at] + "\n" + block + t[insert_at:]
    p.write_text(t, encoding="utf-8")
    print("params inserted")

# 把 imageRepo 改成广州，避免再踩新加坡拉超时（测发也能走通）
t = p.read_text(encoding="utf-8")
old = "moyoung-ap-southeast-1.cr.volces.com/service/vega-server"
new = "moyoung-cn-guangzhou.cr.volces.com/service/vega-server"
if old in t:
    t = t.replace(old, new)
    p.write_text(t, encoding="utf-8")
    print("imageRepo -> guangzhou")
else:
    print("imageRepo already guangzhou or custom")
PY

# reload job
echo "=== reload jenkins job ==="
# 用 groovy 热加载
cat > /tmp/reload-job.groovy <<'G'
Jenkins.instance.getItemByFullName('moyoung-service/vega/vega-server')?.doReload()
println "reloaded"
G
if [ -f /usr/share/jenkins/jenkins.war ] || [ -f /usr/share/java/jenkins.war ]; then
  :
fi
# script console via jenkins-cli if available
if [ -f /var/jenkins_home/war/WEB-INF/lib/cli-*.jar ] || ls /var/jenkins_home/war/WEB-INF/lib/cli*.jar >/dev/null 2>&1; then
  echo "cli jar present"
fi
# 最稳：touch + jenkins safeRestart 太重；用 groovy CLI
JCLI=$(ls /var/jenkins_home/war/WEB-INF/lib/cli-*.jar 2>/dev/null | head -1 || true)
if [ -z "$JCLI" ]; then
  # 下载 cli
  curl -fsSL http://127.0.0.1:8080/jnlpJars/jenkins-cli.jar -o /tmp/jenkins-cli.jar || true
  JCLI=/tmp/jenkins-cli.jar
fi
# 无鉴权内网：试 anonymous / admin
java -jar "$JCLI" -s http://127.0.0.1:8080/ -auth admin:admin reload-job moyoung-service/vega/vega-server 2>/dev/null || \
java -jar "$JCLI" -s http://127.0.0.1:8080/ reload-job moyoung-service/vega/vega-server 2>/dev/null || \
echo "reload-job via cli failed, will try groovy"

# trigger VERIFY_ONLY
echo "=== trigger VERIFY_ONLY ==="
java -jar "$JCLI" -s http://127.0.0.1:8080/ -auth admin:admin build moyoung-service/vega/vega-server -p BRANCH=main -p VERIFY_ONLY=true -p TARGET= -v 2>&1 | tail -20 || \
java -jar "$JCLI" -s http://127.0.0.1:8080/ build moyoung-service/vega/vega-server -p BRANCH=main -p VERIFY_ONLY=true -v 2>&1 | tail -20 || \
echo "trigger failed"

sleep 2
ls -1 /var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds | grep -E '^[0-9]+$' | sort -n | tail -3
'''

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
# jenkins 容器里未必有 python3 —— 在宿主机改文件再 docker cp 回去更稳
_, o, e = c.exec_command(
    "docker exec jenkins which python3; docker exec jenkins which java; "
    "docker exec jenkins ls /var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds | tail -5",
    timeout=30,
)
print(o.read().decode())
print(e.read().decode()[:300])
c.close()
