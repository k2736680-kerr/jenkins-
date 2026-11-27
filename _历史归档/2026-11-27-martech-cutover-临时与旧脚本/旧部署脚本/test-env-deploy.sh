#!/bin/bash
# 在 10.0.30.155 上发布 martechmng-be 测试环境。
# 由 jenkins-ops 通过 sudo 执行。Jenkins 节点不能直接使用 Docker。
set -euo pipefail

REPO=/home/hadoop/Projects/martechmng-be
STACK=/data/stacks/martechmng-be
SHA="${GIT_FULL:?GIT_FULL is required}"
SHORT="${GIT_SHA:?GIT_SHA is required}"

echo "sync $SHORT"
# GitHub :22 在 155 常超时（banner exchange）；改走 ssh.github.com:443
docker run --rm --entrypoint bash --user root \
  -v /home/hadoop/.ssh:/ssh:ro \
  -v "$REPO":/repo \
  -e SHA="$SHA" \
  jenkins/jenkins:2.580.1-lts-jdk25 -lc '
    id hadoop >/dev/null 2>&1 || useradd -u 1001 -o -M -d /tmp/hh hadoop
    install -d -o 1001 -g 1001 /tmp/hh
    su -s /bin/bash hadoop -c "
      set -euo pipefail
      export HOME=/tmp/hh
      export GIT_SSH_COMMAND=\"ssh -i /ssh/id_ed25519 -p 443 -o HostName=ssh.github.com -o IdentitiesOnly=yes -o UserKnownHostsFile=/ssh/known_hosts -o StrictHostKeyChecking=yes -o ConnectTimeout=20 -o ServerAliveInterval=10 -o ServerAliveCountMax=3 -o BatchMode=yes\"
      cd /repo
      # master 测发时 SHA 在 master 上，只 fetch test 会丢对象
      git fetch origin test master
      git rev-parse --verify \"$SHA^{commit}\" >/dev/null
      git reset --hard \"$SHA\"
      git rev-parse --short HEAD
    "
  '

if [ -n "${APIFOX_TOKEN:-}" ]; then
  echo "sync api docs"
  docker run --rm --network host --user root \
    -e GOPROXY=https://goproxy.cn,direct \
    -v "$REPO":/repo -w /repo \
    golang:1.26.10-alpine \
    sh -c '
      set -e
      adduser -D -u 1001 -h /tmp/hh hadoop 2>/dev/null || true
      install -d -o 1001 -g 1001 /tmp/hh /tmp/gopath /tmp/gocache
      su -s /bin/sh hadoop -c "
        export HOME=/tmp/hh GOPROXY=https://goproxy.cn,direct GOPATH=/tmp/gopath GOCACHE=/tmp/gocache
        export PATH=\$GOPATH/bin:\$PATH
        go install github.com/swaggo/swag/cmd/swag@v1.16.6
        swag init -g cmd/server/main.go -o docs/api --parseDependency --parseInternal
      "
      chown -R 1001:1001 /repo/docs/api
    '
  docker run --rm --entrypoint bash --user root \
    -v /home/hadoop/.ssh:/ssh:ro \
    -v "$REPO":/repo -w /repo \
    jenkins/jenkins:2.580.1-lts-jdk25 -lc '
      id hadoop >/dev/null 2>&1 || useradd -u 1001 -o -M -d /tmp/hh hadoop
      install -d -o 1001 -g 1001 /tmp/hh
      su -s /bin/bash hadoop -c "
        export HOME=/tmp/hh
        export GIT_SSH_COMMAND=\"ssh -i /ssh/id_ed25519 -p 443 -o HostName=ssh.github.com -o IdentitiesOnly=yes -o UserKnownHostsFile=/ssh/known_hosts -o StrictHostKeyChecking=yes -o ConnectTimeout=20 -o ServerAliveInterval=10 -o ServerAliveCountMax=3 -o BatchMode=yes\"
        cd /repo
        git add docs/api
        if git diff --staged --quiet; then
          echo \"Swagger docs unchanged; skip commit\"
        else
          git -c user.name=\"github-actions[bot]\" -c user.email=\"github-actions[bot]@users.noreply.github.com\" commit -m \"chore: update swagger docs\"
          # push 最多等 90 秒，避免挂死整次部署
          timeout 90 git push origin HEAD:test
        fi
      "
    '
  SHA=$(git -c safe.directory="$REPO" -C "$REPO" rev-parse HEAD)
  SHORT=$(git -c safe.directory="$REPO" -C "$REPO" rev-parse --short HEAD)
  echo "import apifox"
  APIFOX_TOKEN="$APIFOX_TOKEN" python3 - << 'PY'
import json, os, urllib.request
from pathlib import Path
spec = json.loads(Path("/home/hadoop/Projects/martechmng-be/docs/api/swagger.json").read_text(encoding="utf-8"))
payload = {
    "input": json.dumps(spec, ensure_ascii=False),
    "options": {
        "endpointOverwriteBehavior": "OVERWRITE_EXISTING",
        "schemaOverwriteBehavior": "OVERWRITE_EXISTING",
        "updateFolderOfChangedEndpoint": True,
        "prependBasePath": False,
        "targetBranchId": 8329840,
    },
}
req = urllib.request.Request(
    "https://api.apifox.com/v1/projects/7392648/import-openapi?locale=zh-CN",
    data=json.dumps(payload).encode("utf-8"),
    headers={
        "X-Apifox-Api-Version": "2024-03-28",
        "Authorization": "Bearer " + os.environ["APIFOX_TOKEN"],
        "Content-Type": "application/json",
        "Accept": "application/json",
        "User-Agent": "martechmng-apifox-sync/1.0",
    },
    method="POST",
)
with urllib.request.urlopen(req, timeout=120) as resp:
    body = json.loads(resp.read().decode("utf-8"))
counters = (body.get("data") or {}).get("counters") or {}
errors = (body.get("data") or {}).get("errors") or []
print("apifox created", counters.get("endpointCreated", 0),
      "updated", counters.get("endpointUpdated", 0),
      "ignored", counters.get("endpointIgnored", 0),
      "failed", counters.get("endpointFailed", 0),
      "errors", len(errors))
if int(counters.get("endpointFailed") or 0) > 0 or len(errors) > 0:
    raise SystemExit("Apifox import failed")
PY
fi

echo "migrate"
python3 - << 'PY'
from pathlib import Path
import os, urllib.parse
lines = Path("/home/hadoop/Projects/martechmng-be/config.yaml").read_text(errors="replace").splitlines()
vals = {}
in_db = False
for line in lines:
    if line.startswith("database:"):
        in_db = True
        continue
    if in_db and line and not line.startswith(" "):
        break
    if not in_db or ":" not in line:
        continue
    k, v = line.strip().split(":", 1)
    vals[k] = v.strip().strip('"').strip("'")
need = ("host", "port", "user", "password", "dbname", "sslmode")
missing = [k for k in need if not vals.get(k)]
if missing:
    raise SystemExit("config.yaml database missing " + ",".join(missing))
url = "postgres://{user}:{password}@{host}:{port}/{dbname}?sslmode={sslmode}".format(
    user=urllib.parse.quote(vals["user"], safe=""),
    password=urllib.parse.quote(vals["password"], safe=""),
    host=vals["host"],
    port=vals["port"],
    dbname=vals["dbname"],
    sslmode=vals["sslmode"],
)
Path("/tmp/mig.url").write_text(url)
os.chmod("/tmp/mig.url", 0o600)
print("database", vals["host"], vals["port"], vals["dbname"])
PY
DBURL=$(cat /tmp/mig.url)
rm -f /tmp/mig.url
# 本地最大 migration 版本（文件名前缀数字）
LOCAL_MAX=$(ls -1 "$REPO/migrations"/*.up.sql 2>/dev/null | sed -E 's#.*/0*([0-9]+)_.+#\1#' | sort -n | tail -1)
LOCAL_MAX=${LOCAL_MAX:-0}
echo "migrate local_max=${LOCAL_MAX}"
# DB 版本若超前且无对应文件（曾误 force / 脏数据），先对齐到本地 max，再 up
VER_OUT=$(migrate -path "$REPO/migrations" -database "$DBURL" version 2>&1 || true)
echo "migrate version_raw ${VER_OUT}" | sed -E 's#postgres://[^ ]+#postgres://<redacted>#g'
if echo "$VER_OUT" | grep -qi 'dirty'; then
  echo "ERROR: migration dirty; refuse to deploy" >&2
  echo "$VER_OUT" | sed -E 's#postgres://[^ ]+#postgres://<redacted>#g' >&2
  exit 1
fi
DB_VER=$(echo "$VER_OUT" | tr -d '\r' | grep -Eo '[0-9]+' | head -1 || true)
if echo "$VER_OUT" | grep -q 'no migration found for version'; then
  DB_VER=$(echo "$VER_OUT" | sed -nE 's/.*version ([0-9]+).*/\1/p' | head -1)
fi
if [ -n "${DB_VER:-}" ] && [ "$DB_VER" -gt "$LOCAL_MAX" ]; then
  echo "WARN: DB version ${DB_VER} > local_max=${LOCAL_MAX} (no matching file); force to ${LOCAL_MAX}"
  migrate -path "$REPO/migrations" -database "$DBURL" force "$LOCAL_MAX" 2>&1 | sed -E 's#postgres://[^ ]+#postgres://<redacted>#g'
fi
migrate -path "$REPO/migrations" -database "$DBURL" up 2>&1 | sed -E 's#postgres://[^ ]+#postgres://<redacted>#g'
VER=$(migrate -path "$REPO/migrations" -database "$DBURL" version 2>&1 | sed -E 's#postgres://[^ ]+#postgres://<redacted>#g' || true)
echo "migrate version ${VER}"

REGISTRY_HOST="${REGISTRY_HOST:-moyoung-ap-southeast-1.cr.volces.com}"
IMAGE_REPO="${IMAGE_REPO:-${REGISTRY_HOST}/ad_products/martechmng-be}"
IMAGE="${IMAGE_REPO}:${SHORT}"
# DEPLOY_IMAGE 只在回滚演练时传入。正常发布不设置。
if [ -n "${DEPLOY_IMAGE:-}" ]; then
  IMAGE="$DEPLOY_IMAGE"
fi
STATE="$STACK/current-image"

# 钉钉只由 Jenkins 库 goCdPipeline.notifyDingCard 发送。这里再发会变成旧的纯文本模板。

if [ -f "$STATE" ] && [ "$(tr -d '[:space:]' < "$STATE")" = "$IMAGE" ]; then
  code=$(curl -s -m 3 -o /dev/null -w '%{http_code}' http://127.0.0.1:8082/ || true)
  if [ "$code" = "404" ] || [ "$code" = "200" ] || [ "$code" = "401" ]; then
    echo "already running $IMAGE"
    exit 0
  fi
fi

if [ -z "${DEPLOY_IMAGE:-}" ]; then
  if [ -n "${REGISTRY_PASSWORD:-}" ]; then
    echo "docker login ${REGISTRY_HOST}"
    printf '%s' "$REGISTRY_PASSWORD" | docker login "$REGISTRY_HOST" --username "${REGISTRY_USER:?REGISTRY_USER is required}" --password-stdin >/dev/null
  fi

  echo "build $IMAGE"
  cd "$REPO"
  docker build --network=host -t "$IMAGE" .
  echo "push $IMAGE"
  docker push "$IMAGE"
else
  echo "deploy image override $IMAGE"
fi

PREV=""
if [ -f "$STATE" ]; then
  PREV=$(tr -d '[:space:]' < "$STATE")
fi
if [ -z "$PREV" ]; then
  PREV=$(docker inspect -f '{{.Config.Image}}' martechmng-be 2>/dev/null || true)
fi
echo "previous=${PREV:-none}"

wait_http() {
  # 应用启动要初始化 AdMob 等外网客户端，实测约 150s 才监听 8082。
  # 只等 24s 会把正常启动误判成失败，并连带触发一次同样等不够的回滚。
  local code poll=0
  while [ "$poll" -lt 90 ]; do
    poll=$((poll + 1))
    code=$(curl -s -m 3 -o /dev/null -w '%{http_code}' http://127.0.0.1:8082/ || true)
    if [ "$code" = "404" ] || [ "$code" = "200" ] || [ "$code" = "401" ]; then
      return 0
    fi
    if ! docker inspect -f '{{.State.Running}}' martechmng-be 2>/dev/null | grep -q true; then
      echo "container exited while waiting (poll ${poll})"
      return 1
    fi
    sleep 2
  done
  return 1
}

cd "$STACK"
# 每次部署重写 compose：与 #307 一致，只挂 config + admob（static/data 在镜像内）
# 避免沿用旧 yaml 把宿主 static/data 盖住 bake 内容
cat > "$STACK/docker-compose.yaml" <<'YAML'
services:
  app:
    image: ${MARTECH_IMAGE:-martechmng-be:latest}
    container_name: martechmng-be
    ports:
      - "8082:8082"
    volumes:
      - /home/hadoop/Projects/martechmng-be/config.yaml:/app/config.yaml:ro
      - /home/hadoop/Projects/martechmng-be/pkg/storage/admob:/app/pkg/storage/admob
    environment:
      OTEL_SDK_DISABLED: "false"
      OTEL_EXPORTER_OTLP_ENDPOINT: http://host.docker.internal:4318
      OTEL_EXPORTER_OTLP_PROTOCOL: http/protobuf
      OTEL_EXPORTER_OTLP_INSECURE: true
      OTEL_EXPORTER_OTLP_HEADERS: authorization=39a4551b-8d25-4284-a48e-bfc9e3a13261
      OTEL_SERVICE_NAME: martechmng-be
      OTEL_SERVICE_VERSION: test
      OTEL_RESOURCE_ATTRIBUTES: deployment.environment.name=test
    restart: unless-stopped
    extra_hosts:
      - "host.docker.internal:host-gateway"
    logging:
      driver: "json-file"
      options:
        max-size: "100m"
        max-file: "7"
YAML
echo "compose up $IMAGE"
MARTECH_IMAGE="$IMAGE" docker compose up -d --force-recreate
if ! wait_http; then
  echo "app did not answer on :8082"
  docker logs --tail 40 martechmng-be || true
  rollback_note="没有上一版镜像，未回滚"
  if [ -n "$PREV" ] && [ "$PREV" != "$IMAGE" ]; then
    echo "rollback to $PREV"
    MARTECH_IMAGE="$PREV" docker compose up -d --force-recreate
    if wait_http; then
      echo "rolled back to $PREV"
      rollback_note="已回滚到 ${PREV}"
    else
      echo "rollback failed"
      docker logs --tail 40 martechmng-be || true
      rollback_note="回滚失败，上一版是 ${PREV}"
    fi
  fi
  echo "health check failed (${rollback_note}); dingtalk left to pipeline"
  exit 1
fi
printf '%s\n' "$IMAGE" > "$STATE"
docker ps --filter name=martechmng-be --format 'table {{.Names}}\t{{.Status}}\t{{.Image}}'
echo "test env up image=$IMAGE"
echo "dingtalk left to pipeline card"
