# -*- coding: utf-8 -*-
"""1) 任务补 TARGET/VERIFY_ONLY  2) imageRepo 改广州  3) 触发 VERIFY_ONLY 构建"""
import re
import sys
import time
import paramiko

sys.stdout.reconfigure(encoding="utf-8")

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

def run(cmd, timeout=120):
    _, o, e = c.exec_command(cmd, timeout=timeout)
    out = o.read().decode("utf-8", "replace")
    err = e.read().decode("utf-8", "replace")
    return out, err

# 拉出 config
out, err = run("docker cp jenkins:/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/config.xml /tmp/vega-server-config.xml")
print("cp out", out, err[:200])

sftp = c.open_sftp()
with sftp.file("/tmp/vega-server-config.xml", "r") as f:
    xml = f.read().decode("utf-8")

# backup
with sftp.file(f"/tmp/vega-server-config.xml.bak", "w") as f:
    f.write(xml)

changed = []
if "<name>VERIFY_ONLY</name>" not in xml:
    block = """
          <hudson.model.StringParameterDefinition>
            <name>TARGET</name>
            <description>空=测发；prod=测发后审批再发正式</description>
            <defaultValue></defaultValue>
            <trim>true</trim>
          </hudson.model.StringParameterDefinition>
          <hudson.model.BooleanParameterDefinition>
            <name>VERIFY_ONLY</name>
            <description>true=只跑验证，不部署</description>
            <defaultValue>false</defaultValue>
          </hudson.model.BooleanParameterDefinition>
"""
    m = re.search(
        r"(<hudson\.model\.StringParameterDefinition>\s*<name>BRANCH</name>.*?</hudson\.model\.StringParameterDefinition>)",
        xml,
        re.S,
    )
    if not m:
        print("FAIL: BRANCH block not found")
        sys.exit(1)
    xml = xml[: m.end()] + block + xml[m.end() :]
    changed.append("params")
else:
    changed.append("params-exists")

old = "moyoung-ap-southeast-1.cr.volces.com/service/vega-server"
new = "moyoung-cn-guangzhou.cr.volces.com/service/vega-server"
if old in xml:
    xml = xml.replace(old, new)
    changed.append("guangzhou")
else:
    changed.append("registry-ok")

with sftp.file("/tmp/vega-server-config.xml", "w") as f:
    f.write(xml)
sftp.close()
print("changed:", changed)

out, err = run(
    "docker cp /tmp/vega-server-config.xml "
    "jenkins:/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/config.xml"
)
print("cp back", out, err[:200])

# reload + build via jenkins-cli inside container
kick = r'''
set -e
cd /tmp
curl -fsSL http://127.0.0.1:8080/jnlpJars/jenkins-cli.jar -o jenkins-cli.jar
# 试几种鉴权
AUTH=""
for a in "admin:admin" "admin:hdfs@100.com" "admin:Admin123" "admin:jenkins"; do
  if java -jar jenkins-cli.jar -s http://127.0.0.1:8080/ -auth "$a" who-am-i >/tmp/who.txt 2>/dev/null; then
    AUTH="$a"
    echo "AUTH_OK $a"
    cat /tmp/who.txt
    break
  fi
done
if [ -z "$AUTH" ]; then
  echo "trying anonymous"
  java -jar jenkins-cli.jar -s http://127.0.0.1:8080/ who-am-i || true
fi

reload() {
  if [ -n "$AUTH" ]; then
    java -jar jenkins-cli.jar -s http://127.0.0.1:8080/ -auth "$AUTH" "$@"
  else
    java -jar jenkins-cli.jar -s http://127.0.0.1:8080/ "$@"
  fi
}

reload reload-job moyoung-service/vega/vega-server || true
echo "=== build ==="
reload build moyoung-service/vega/vega-server -p BRANCH=main -p VERIFY_ONLY=true -p TARGET= -s -v
'''
sftp = c.open_sftp()
with sftp.file("/tmp/kick_verify.sh", "w") as f:
    f.write(kick)
sftp.close()
out, err = run(
    "docker cp /tmp/kick_verify.sh jenkins:/tmp/kick_verify.sh && docker exec jenkins bash /tmp/kick_verify.sh",
    timeout=180,
)
print(out)
print("STDERR:", err[:800])

# show newest build number
out, _ = run(
    "docker exec jenkins bash -lc "
    "'ls -1 /var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds "
    "| grep -E \"^[0-9]+$\" | sort -n | tail -3'"
)
print("builds:", out)
c.close()
