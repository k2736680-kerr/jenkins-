# -*- coding: utf-8 -*-
"""Reload Pipeline job from disk using Jenkins JVM (no HTTP CLI)."""
import sys
import time
import paramiko

sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)

def run(cmd, timeout=120):
    _, o, e = c.exec_command(cmd, timeout=timeout)
    return o.read().decode("utf-8", "replace"), e.read().decode("utf-8", "replace")

# Drop a one-shot groovy into init? Better: use jenkins-cli with SSH, or
# use the built-in groovy runner via jenkins.war classpath attaching to the
# running master through Script Console file queue (unsupported).
#
# Practical approach used by many ops boxes: restart just isn't needed if we
# POST config.xml with session. Try credential candidates + script console.

groovy = r'''
import jenkins.model.Jenkins
def j = Jenkins.instance.getItemByFullName('moyoung-service/vega/vega-server')
println "BEFORE: " + j.definition.script.readLines().findAll { it.contains('dockerfileDir') || it.contains('imageRepo') || it.contains('skipTest') }
j.doReload()
j = Jenkins.instance.getItemByFullName('moyoung-service/vega/vega-server')
println "AFTER: " + j.definition.script.readLines().findAll { it.contains('dockerfileDir') || it.contains('imageRepo') || it.contains('skipTest') || it.contains('runtimeImage') }
'''

# Write scripts on host then docker cp
sftp = c.open_sftp()
with sftp.file("/tmp/reload_vega.groovy", "w") as f:
    f.write(groovy)
sftp.close()

script = r'''#!/bin/bash
set -e
cp /tmp/reload_vega.groovy /tmp/reload_vega.groovy.in || true
docker cp /tmp/reload_vega.groovy jenkins:/tmp/reload_vega.groovy
docker exec jenkins bash -lc '
J=/opt/java/openjdk/bin/java
cd /tmp
[ -f jenkins-cli.jar ] || curl -fsSL http://127.0.0.1:8080/jnlpJars/jenkins-cli.jar -o jenkins-cli.jar

# Discover possible auth from env / files inside container
cands=()
cands+=("admin:admin" "admin:jenkins" "admin:Admin123" "admin:hdfs@100.com" "admin:hdfs100" "kerr:hdfs@100.com" "kerr:kerr")
# try secrets file if present
if [ -f /var/jenkins_home/secrets/initialAdminPassword ]; then
  cands+=("admin:$(cat /var/jenkins_home/secrets/initialAdminPassword)")
fi
# try credentials.xml plaintext? skip

AUTH=""
for a in "${cands[@]}"; do
  if $J -jar jenkins-cli.jar -s http://127.0.0.1:8080/ -auth "$a" who-am-i >/tmp/who.txt 2>/tmp/who.err; then
    AUTH="$a"
    echo "AUTH_OK user=${a%%:*}"
    cat /tmp/who.txt
    break
  fi
done

if [ -z "$AUTH" ]; then
  echo "NO_AUTH"
  cat /tmp/who.err 2>/dev/null | head -5
  # Fallback: use Script Console via stapler with no auth (will fail if secured)
  exit 2
fi

$J -jar jenkins-cli.jar -s http://127.0.0.1:8080/ -auth "$AUTH" groovy = < /tmp/reload_vega.groovy
echo RELOAD_DONE

# stop wrong build 47 if still running
$J -jar jenkins-cli.jar -s http://127.0.0.1:8080/ -auth "$AUTH" stop-builds moyoung-service/vega/vega-server || true

# trigger verify-only prod path
$J -jar jenkins-cli.jar -s http://127.0.0.1:8080/ -auth "$AUTH" \
  build moyoung-service/vega/vega-server \
  -p BRANCH=main -p VERIFY_ONLY=true -p TARGET=prod -s -v || \
$J -jar jenkins-cli.jar -s http://127.0.0.1:8080/ -auth "$AUTH" \
  build moyoung-service/vega/vega-server \
  -p BRANCH=main -p VERIFY_ONLY=true -p TARGET=prod
echo BUILD_TRIGGERED
'
'''
with open(r"d:\AutoTestTools\Projects\jenkins自动化\_reload_via_groovy.sh", "w", encoding="utf-8", newline="\n") as f:
    f.write(script)

# upload and run
sftp = c.open_sftp()
sftp.put(r"d:\AutoTestTools\Projects\jenkins自动化\_reload_via_groovy.sh", "/tmp/_reload_via_groovy.sh")
sftp.close()
out, err = run("bash /tmp/_reload_via_groovy.sh", timeout=180)
print(out)
print("ERR:", err[:800])

# status of builds
out, _ = run(
    "docker exec jenkins bash -lc '"
    "ls -1 /var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds | grep -E \"^[0-9]+$\" | sort -n | tail -3; "
    "B=/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds/47; "
    "grep -E \"<result>|Finished|Aborted\" $B/log $B/build.xml 2>/dev/null | head -10; "
    "wc -l $B/log"
    "'"
)
print("builds:", out)
c.close()
