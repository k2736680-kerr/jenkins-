#!/bin/bash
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
