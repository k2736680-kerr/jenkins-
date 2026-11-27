#!/bin/bash
set -euo pipefail

echo "==== 1) patch goApiDocs on host mount ===="
python3 /tmp/_patch_goApiDocs.py
# fix ownership for gnillor git
docker exec -u root jenkins bash -lc '
set -e
chown gnillor:gnillor /var/jenkins_home/jenkins-library-mirror/vars/goApiDocs.groovy
cd /var/jenkins_home/jenkins-library-mirror
git config --global --add safe.directory /var/jenkins_home/jenkins-library-mirror || true
if su -s /bin/bash gnillor -c "cd /var/jenkins_home/jenkins-library-mirror && git diff --quiet vars/goApiDocs.groovy"; then
  echo "goApiDocs no diff"
else
  su -s /bin/bash gnillor -c "cd /var/jenkins_home/jenkins-library-mirror && git add vars/goApiDocs.groovy && git -c user.name=jenkins-ops -c user.email=ops@local commit -m \"go-image: tolerate empty APIFOX_BRANCH under set -u\" && git log -1 --oneline"
fi
'

echo "==== 2) overrides ===="
cat > /data/stacks/martechmng-be/docker-compose.override.yaml <<'YAML'
# 手改；流水线不覆盖。挂载与环境差异。
# config.yaml server.port=8082，必须映射到容器 8082。
services:
  app:
    ports:
      - "8082:8082"
    volumes:
      - /home/hadoop/Projects/martechmng-be/config.yaml:/app/config.yaml:ro
      - /home/hadoop/Projects/martechmng-be/pkg/storage/admob:/app/pkg/storage/admob:rw
    environment:
      OTEL_SERVICE_VERSION: test
      OTEL_EXPORTER_OTLP_ENDPOINT: http://host.docker.internal:4318
      OTEL_RESOURCE_ATTRIBUTES: deployment.environment.name=test
YAML
cat > /data/stacks/martechmng-be-trial/docker-compose.override.yaml <<'YAML'
services:
  app:
    container_name: martechmng-be-trial
    ports:
      - "19082:8082"
    volumes:
      - /home/hadoop/Projects/martechmng-be/config.yaml:/app/config.yaml:ro
      - /home/hadoop/Projects/martechmng-be/pkg/storage/admob:/app/pkg/storage/admob:rw
    environment:
      OTEL_SERVICE_VERSION: test-trial
      OTEL_EXPORTER_OTLP_ENDPOINT: http://host.docker.internal:4318
      OTEL_RESOURCE_ATTRIBUTES: deployment.environment.name=test-trial
YAML
docker rm -f martechmng-be-trial 2>/dev/null || true
echo "overrides ok"

echo "==== 3) business-repo compose note ===="
python3 - <<'PY'
from pathlib import Path
p = Path("/home/hadoop/Projects/martechmng-be/deploy/docker-compose.yaml")
if p.exists():
    for ln in p.read_text().splitlines():
        if "PUBLISH" in ln or ":808" in ln:
            print(ln)
else:
    print("no local compose")
PY

echo "==== 4) update Job script ===="
python3 <<'PY'
from pathlib import Path
import html, re, shutil
from datetime import datetime

job = Path("/data/volumes/jenkins/jobs/martechmng-be-ci/config.xml")
new_script = Path("/tmp/martechmng-be-Jenkinsfile.cutover.groovy").read_text(encoding="utf-8")
if new_script.startswith("\ufeff"):
    new_script = new_script[1:]
ts = datetime.now().strftime("%Y%m%d-%H%M%S")
bak = Path(f"/tmp/martechmng-be-ci-config.xml.bak-{ts}")
shutil.copy2(job, bak)
print("backup", bak)

t = job.read_text(encoding="utf-8")
esc = (new_script
       .replace("&", "&amp;")
       .replace("<", "&lt;")
       .replace(">", "&gt;")
       .replace('"', "&quot;")
       .replace("'", "&apos;"))
m = re.search(r"(<script>)(.*?)(</script>)", t, re.S)
if not m:
    raise SystemExit("no <script> in config.xml")
t2 = t[:m.start(2)] + esc + t[m.end(2):]
job.write_text(t2, encoding="utf-8")
t3 = job.read_text(encoding="utf-8")
m3 = re.search(r"<script>(.*?)</script>", t3, re.S)
s = html.unescape(m3.group(1))
assert "goImageFromDockerfile" in s
assert "martechmng-be-trial" not in s
assert "projectName       : 'martechmng-be'" in s
assert "jenkins-library@go-image" in s
print("job script updated, lines", s.count("\n")+1)
print("goImageFromDockerfile", True)
print("apiDocs swag install", "go install github.com/swaggo/swag" in s)
PY

echo "==== 5) backup 8082 image tag ===="
mkdir -p /data/stacks/martechmng-be/backup
docker inspect martechmng-be --format '{{.Config.Image}}' > /data/stacks/martechmng-be/backup/pre-cutover-image.txt 2>/dev/null || true
cp -a /data/stacks/martechmng-be/docker-compose.yaml /data/stacks/martechmng-be/backup/docker-compose.yaml.pre-cutover 2>/dev/null || true
cat /data/stacks/martechmng-be/backup/pre-cutover-image.txt || true
curl -s -o /dev/null -w "8082:%{http_code}\n" http://127.0.0.1:8082/ || true
echo DONE
