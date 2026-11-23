#!/bin/bash
# 正式服部署：155 build/push → 生产库迁移 → deploy@prod pull/up。
# stack 一体目录 /data/stacks/martechmng-be/：
#   - config.yaml、admob/ 事先放好（不经 Jenkins 下发）
#   - static/data 打进镜像，不挂卷
#   - current-image 仅在 compose 成功后写入
#
# 数据库迁移：沿用 GHA run-database-migrations.yml 的判定顺序
#   解析最大迁移编号 → migrate version → 查 dirty → migrate up → 校验版本
#   迁移失败即停，不继续部署（与 GHA 时期的门禁一致）。
set -euo pipefail

KEY="${PROD_SSH_KEY:-/usr/local/sbin/jenkins-ops/keys/martech-prod-deploy}"
KNOWN="${PROD_KNOWN_HOSTS:-/usr/local/sbin/jenkins-ops/keys/prod-known_hosts}"
PROD_HOST="${PROD_SSH_HOST:-prod}"
PROD_PORT="${PROD_SSH_PORT:-8722}"
PROD_USER="${PROD_SSH_USER:-deploy}"

REPO=/home/hadoop/Projects/martechmng-be
STACK=/data/stacks/martechmng-be

SHORT="${GIT_SHA:?GIT_SHA is required}"
SHA="${GIT_FULL:?GIT_FULL is required}"

REGISTRY_HOST="${REGISTRY_HOST:-moyoung-ap-southeast-1.cr.volces.com}"
IMAGE_REPO="${IMAGE_REPO:-${REGISTRY_HOST}/ad_products/martechmng-be}"
IMAGE="${IMAGE_REPO}:${SHORT}"
if [ -n "${DEPLOY_IMAGE:-}" ]; then
  IMAGE="$DEPLOY_IMAGE"
fi

if [ ! -f "$KEY" ]; then
  echo "missing prod ssh key: $KEY"
  exit 1
fi

ssh_prod() {
  ssh -i "$KEY" -p "$PROD_PORT" \
    -o IdentitiesOnly=yes \
    -o StrictHostKeyChecking=yes \
    -o UserKnownHostsFile="$KNOWN" \
    -o ConnectTimeout=20 \
    -o ServerAliveInterval=10 \
    -o BatchMode=yes \
    "${PROD_USER}@${PROD_HOST}" "$@"
}

echo "prod deploy image=$IMAGE sha=$SHORT"

echo "sync repo on jump host"
docker run --rm --entrypoint bash --user root \
  -v /home/hadoop/.ssh:/ssh:ro \
  -v "$REPO":/repo \
  -e SHA="$SHA" \
  jenkins/jenkins:2.580.1-lts-jdk25 -lc '
    id hadoop >/dev/null 2>&1 || useradd -u 1001 -o -M -d /tmp/hh hadoop
    install -d -o 1001 -g 1001 /tmp/hh
    su -s /bin/bash hadoop -c "
      export HOME=/tmp/hh
      set -euo pipefail
      export GIT_SSH_COMMAND=\"ssh -i /ssh/id_ed25519 -p 443 -o HostName=ssh.github.com -o IdentitiesOnly=yes -o UserKnownHostsFile=/ssh/known_hosts -o StrictHostKeyChecking=yes -o ConnectTimeout=20 -o ServerAliveInterval=10 -o ServerAliveCountMax=3 -o BatchMode=yes\"
      cd /repo
      git fetch origin master test
      git rev-parse --verify \"$SHA^{commit}\" >/dev/null
      git reset --hard \"$SHA\"
      git rev-parse --short HEAD
    "
  '

if [ -z "${DEPLOY_IMAGE:-}" ]; then
  if [ -n "${REGISTRY_PASSWORD:-}" ]; then
    echo "docker login ${REGISTRY_HOST} on jump"
    printf '%s' "$REGISTRY_PASSWORD" | docker login "$REGISTRY_HOST" \
      --username "${REGISTRY_USER:?REGISTRY_USER is required}" --password-stdin >/dev/null
  fi
  echo "build+push $IMAGE on jump"
  cd "$REPO"
  docker build --network=host -t "$IMAGE" .
  docker push "$IMAGE"
fi

echo "ensure stack on prod"
ssh_prod "mkdir -p '$STACK'"

# config / admob 必须事先放好，不由 Jenkins 下发
ssh_prod "
  test -f '$STACK/config.yaml' || { echo 'NEED_CONFIG: $STACK/config.yaml'; exit 10; }
  test -d '$STACK/admob' || { echo 'NEED_ADMOB_DIR: $STACK/admob'; exit 10; }
"

# —— 数据库迁移（沿用 GHA 时期的策略；失败即停，不部署）——
echo "db migrate check"
MIG_DIR="$REPO/migrations"
if [ ! -d "$MIG_DIR" ]; then
  echo "missing migrations dir: $MIG_DIR"
  exit 1
fi

# 目标 schema 版本 = 本地 migrations 里最大的 6 位编号
TARGET_SCHEMA_VERSION=$(
  find "$MIG_DIR" -maxdepth 1 -type f -name '*.up.sql' -print |
    sed -nE 's#^.*/([0-9]{6})_.*\.up\.sql$#\1#p' |
    awk '{ print $1 + 0 }' |
    sort -n |
    tail -1
)
if ! [[ "${TARGET_SCHEMA_VERSION:-}" =~ ^[0-9]+$ ]] || [ "$TARGET_SCHEMA_VERSION" -le 0 ]; then
  echo "无法从 migration 文件解析目标 schema 版本: ${TARGET_SCHEMA_VERSION:-empty}"
  exit 1
fi
echo "target schema version: $TARGET_SCHEMA_VERSION"

if ! command -v migrate >/dev/null 2>&1; then
  echo "migrate not installed on $(hostname)"
  exit 1
fi

# 生产库 DSN 由生产机 config.yaml 解析后回传（密码不经过日志）
DBURL=$(ssh_prod 'bash -s' <<'DSN'
set -euo pipefail
CFG=/data/stacks/martechmng-be/config.yaml
python3 - "$CFG" <<'PY'
import re, sys, urllib.parse
t = open(sys.argv[1]).read()
m = re.search(r'^database:(.*?)(?=^\S)', t, re.S | re.M)
if not m:
    raise SystemExit("config.yaml has no database section")
vals = {}
for line in m.group(1).splitlines():
    if ":" not in line:
        continue
    k, v = line.strip().split(":", 1)
    v = v.split("#", 1)[0].strip().strip('"').strip("'")
    vals[k] = v
need = ("host", "port", "user", "password", "dbname")
missing = [k for k in need if not vals.get(k)]
if missing:
    raise SystemExit("config.yaml database missing " + ",".join(missing))
print("postgres://{u}:{p}@{h}:{port}/{db}?sslmode={ssl}".format(
    u=urllib.parse.quote(vals["user"], safe=""),
    p=urllib.parse.quote(vals["password"], safe=""),
    h=vals["host"],
    port=vals["port"],
    db=vals["dbname"],
    ssl=vals.get("sslmode") or "disable",
))
PY
DSN
)
if [ -z "${DBURL:-}" ]; then
  echo "failed to resolve prod database url"
  exit 1
fi

# 生产库监听在生产机本机；在 155 上执行迁移要改走生产机的可达地址。
# DB_HOST_OVERRIDE 可显式指定，否则用 PROD_HOST 解析出的地址。
DB_HOST_OVERRIDE="${DB_HOST_OVERRIDE:-}"
if [ -z "$DB_HOST_OVERRIDE" ]; then
  DB_HOST_OVERRIDE=$(getent hosts "$PROD_HOST" 2>/dev/null | awk '{print $1; exit}')
fi
if [ -z "$DB_HOST_OVERRIDE" ]; then
  DB_HOST_OVERRIDE="$PROD_HOST"
fi
DBURL="${DBURL//@127.0.0.1:/@${DB_HOST_OVERRIDE}:}"
DBURL="${DBURL//@localhost:/@${DB_HOST_OVERRIDE}:}"
echo "db host for migration: $DB_HOST_OVERRIDE"

# 当前版本（golang-migrate 把 version 输出写到 stderr）
set +e
CURRENT_VERSION_OUTPUT=$(migrate -path "$MIG_DIR" -database "$DBURL" version 2>&1)
CURRENT_VERSION_STATUS=$?
set -e

if [ "$CURRENT_VERSION_STATUS" -ne 0 ]; then
  if echo "$CURRENT_VERSION_OUTPUT" | grep -qi "no migration"; then
    CURRENT_VERSION=0
  else
    echo "$CURRENT_VERSION_OUTPUT" | sed -E 's#postgres://[^ ]+#postgres://<redacted>#g'
    exit "$CURRENT_VERSION_STATUS"
  fi
else
  CURRENT_VERSION=$(echo "$CURRENT_VERSION_OUTPUT" | awk '{print $1}')
fi

if echo "$CURRENT_VERSION_OUTPUT" | grep -qi "dirty"; then
  echo "数据库 migration 处于 dirty 状态: $CURRENT_VERSION_OUTPUT"
  exit 1
fi
if ! [[ "${CURRENT_VERSION:-}" =~ ^[0-9]+$ ]]; then
  echo "无法解析当前 migration 版本: $CURRENT_VERSION_OUTPUT"
  exit 1
fi

echo "database schema before: $CURRENT_VERSION (target $TARGET_SCHEMA_VERSION)"
if [ "$CURRENT_VERSION" -lt "$TARGET_SCHEMA_VERSION" ]; then
  echo "running migrate up"
  migrate -path "$MIG_DIR" -database "$DBURL" up 2>&1 |
    sed -E 's#postgres://[^ ]+#postgres://<redacted>#g'
else
  echo "database schema already at target, skip migrate up"
fi

MIGRATION_VERSION=$(migrate -path "$MIG_DIR" -database "$DBURL" version 2>&1 || echo unknown)
echo "database schema after: $MIGRATION_VERSION"
if ! [[ "$MIGRATION_VERSION" =~ ^[0-9]+$ ]]; then
  echo "无法验证部署所需 schema 版本: $MIGRATION_VERSION"
  exit 1
fi
if [ "$MIGRATION_VERSION" -lt "$TARGET_SCHEMA_VERSION" ]; then
  echo "Database schema $MIGRATION_VERSION is below release target $TARGET_SCHEMA_VERSION after migrate up"
  exit 1
fi
echo "db migrate ok (schema=$MIGRATION_VERSION)"

ssh_prod "cat > '$STACK/docker-compose.yaml'" <<'YAML'
services:
  app:
    image: ${MARTECH_IMAGE:-martechmng-be:latest}
    container_name: martechmng-be
    volumes:
      - ./config.yaml:/app/config.yaml:ro
      - ./admob:/app/pkg/storage/admob
    environment:
      OTEL_SDK_DISABLED: "false"
      OTEL_EXPORTER_OTLP_ENDPOINT: http://127.0.0.1:4318
      OTEL_EXPORTER_OTLP_PROTOCOL: http/protobuf
      OTEL_EXPORTER_OTLP_INSECURE: true
      OTEL_EXPORTER_OTLP_HEADERS: authorization=39a4551b-8d25-4284-a48e-bfc9e3a13261
      OTEL_SERVICE_NAME: martechmng-be
      OTEL_SERVICE_VERSION: prod
      OTEL_RESOURCE_ATTRIBUTES: deployment.environment.name=prod
    restart: unless-stopped
    stop_grace_period: 60s
    network_mode: host
    logging:
      driver: "json-file"
      options:
        max-size: "100m"
        max-file: "7"
YAML

echo "compose up on prod"
ssh_prod "cat > /tmp/martech-prod-deploy.env && chmod 600 /tmp/martech-prod-deploy.env" <<EOF
REGISTRY_HOST=${REGISTRY_HOST}
REGISTRY_USER=${REGISTRY_USER:-}
REGISTRY_PASSWORD=${REGISTRY_PASSWORD:-}
MARTECH_IMAGE=${IMAGE}
STACK=${STACK}
EOF

ssh_prod 'bash -s' <<'REMOTE'
set -euo pipefail
set +x
source /tmp/martech-prod-deploy.env
rm -f /tmp/martech-prod-deploy.env
if [ -n "${REGISTRY_PASSWORD:-}" ]; then
  printf '%s' "$REGISTRY_PASSWORD" | docker login "$REGISTRY_HOST" \
    --username "$REGISTRY_USER" --password-stdin >/dev/null
fi
cd "$STACK"
export MARTECH_IMAGE
docker compose pull
# --wait 失败则整段失败，不会写 current-image
docker compose up -d --force-recreate --wait --wait-timeout 120
# 仅成功后记录
printf '%s\n' "$MARTECH_IMAGE" > current-image
chmod 600 current-image
docker compose ps
docker ps --filter name=martechmng-be --format 'table {{.Names}}\t{{.Status}}\t{{.Image}}'
echo "prod up image=$MARTECH_IMAGE stack=$STACK"
echo "dingtalk left to pipeline card"
REMOTE
