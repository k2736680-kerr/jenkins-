#!/bin/bash
# 配置发布：校验 →（可选）备份/写入 config.yaml → 按当前镜像重启 → 健康检查；失败回滚。
# 不拉代码、不 docker build。由 jenkins-ops 经 sudo 调用。
#
# 环境变量（stdin key=value 注入）：
#   TARGET=test|prod
#   DRY_RUN=true|false
#   CHANGE_NOTE=...
#   OPERATOR=...
#   BUILD_URL=...
#   CONFIG_B64=...   # 新配置的 base64（标准，无换行）
set -euo pipefail

TARGET="${TARGET:-test}"
DRY_RUN="${DRY_RUN:-false}"
CHANGE_NOTE="${CHANGE_NOTE:-}"
OPERATOR="${OPERATOR:-unknown}"
BUILD_URL="${BUILD_URL:-}"
CONFIG_B64="${CONFIG_B64:-}"

STACK=/data/stacks/martechmng-be
HISTORY="$STACK/config-history"
KEEP_N=20

KEY="${PROD_SSH_KEY:-/usr/local/sbin/jenkins-ops/keys/martech-prod-deploy}"
KNOWN="${PROD_KNOWN_HOSTS:-/usr/local/sbin/jenkins-ops/keys/prod-known_hosts}"
PROD_HOST="${PROD_SSH_HOST:-prod}"
PROD_PORT="${PROD_SSH_PORT:-8722}"
PROD_USER="${PROD_SSH_USER:-deploy}"

need_fields=("host" "port" "user" "password" "dbname" "sslmode")

die() { echo "ERROR: $*" >&2; exit 1; }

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

redact_yaml() {
  python3 - <<'PY'
import re,sys
text=sys.stdin.read()
# 脱敏常见密钥字段
pat=re.compile(
    r'(?im)^(\s*(?:password|passwd|secret|token|authorization|api[_-]?key|access[_-]?key)\s*:\s*)(.+)$'
)
print(pat.sub(r'\1***', text), end='')
PY
}

validate_yaml() {
  local path="$1"
  python3 - "$path" <<'PY'
import sys
from pathlib import Path
path = Path(sys.argv[1])
raw = path.read_text(encoding="utf-8", errors="replace")
if not raw.strip():
    raise SystemExit("empty config")
# 优先 PyYAML；没有则做轻量 database 段校验
vals = {}
in_db = False
try:
    import yaml  # type: ignore
    data = yaml.safe_load(raw)
    if not isinstance(data, dict):
        raise SystemExit("yaml root must be mapping")
    db = data.get("database")
    if not isinstance(db, dict):
        raise SystemExit("missing database section")
    vals = {k: str(db.get(k) or "").strip() for k in
            ("host", "port", "user", "password", "dbname", "sslmode")}
except ImportError:
    for line in raw.splitlines():
        if line.startswith("database:"):
            in_db = True
            continue
        if in_db and line and not line.startswith((" ", "\t")):
            break
        if not in_db or ":" not in line:
            continue
        k, v = line.strip().split(":", 1)
        vals[k] = v.strip().strip('"').strip("'")
need = ("host", "port", "user", "password", "dbname", "sslmode")
missing = [k for k in need if not vals.get(k)]
if missing:
    raise SystemExit("database missing " + ",".join(missing))
print("validate_ok database", vals.get("host"), vals.get("port"), vals.get("dbname"))
PY
}

diff_redacted() {
  local oldf="$1" newf="$2"
  if [ ! -f "$oldf" ]; then
    echo "(no previous config on target)"
    redact_yaml < "$newf" | sed -n '1,80p'
    return 0
  fi
  python3 - "$oldf" "$newf" <<'PY'
import re,sys,difflib
from pathlib import Path
pat=re.compile(
    r'(?im)^(\s*(?:password|passwd|secret|token|authorization|api[_-]?key|access[_-]?key)\s*:\s*)(.+)$'
)
def red(p):
    return pat.sub(r'\1***', Path(p).read_text(encoding='utf-8', errors='replace')).splitlines(keepends=True)
old,new=red(sys.argv[1]),red(sys.argv[2])
diff=list(difflib.unified_diff(old,new,fromfile='online',tofile='incoming',n=3))
if not diff:
    print('(no textual diff)')
else:
    sys.stdout.writelines(diff[:400])
    if len(diff)>400:
        print('... diff truncated ...')
PY
}

prune_history() {
  local dir="$1"
  [ -d "$dir" ] || return 0
  ls -1t "$dir"/config.yaml.bak.* 2>/dev/null | tail -n +$((KEEP_N+1)) | xargs -r rm -f
}

wait_http_local() {
  local code
  for _ in $(seq 1 18); do
    code=$(curl -sS -m 3 -o /dev/null -w '%{http_code}' http://127.0.0.1:8082/ || true)
    case "$code" in 200|401|404) echo "http=${code}"; return 0 ;; esac
    sleep 2
  done
  echo "http=${code:-none}"
  return 1
}

wait_http_prod() {
  ssh_prod 'bash -s' <<'REMOTE'
set -euo pipefail
code=""
for _ in $(seq 1 18); do
  code=$(curl -sS -m 3 -o /dev/null -w '%{http_code}' http://127.0.0.1:8082/ || true)
  case "$code" in 200|401|404) echo "http=$code"; exit 0 ;; esac
  sleep 2
done
echo "http=${code:-none}"
exit 1
REMOTE
}

resolve_test_config_path() {
  # 优先：运行中容器的 /app/config.yaml 挂载源；否则 stack 约定路径
  local src=""
  src=$(docker inspect -f '{{range .Mounts}}{{if eq .Destination "/app/config.yaml"}}{{.Source}}{{end}}{{end}}' martechmng-be 2>/dev/null || true)
  if [ -n "$src" ]; then
    echo "$src"
    return 0
  fi
  echo "$STACK/config.yaml"
}

[ -n "$CONFIG_B64" ] || die "CONFIG_B64 required"
[ "$TARGET" = "test" ] || [ "$TARGET" = "prod" ] || die "TARGET must be test|prod"
[ -n "$CHANGE_NOTE" ] || die "CHANGE_NOTE required"

WORKDIR=$(mktemp -d)
trap 'rm -rf "$WORKDIR"' EXIT
NEW="$WORKDIR/config.yaml"
printf '%s' "$CONFIG_B64" | base64 -d > "$NEW"
chmod 600 "$NEW"
validate_yaml "$NEW"

mkdir -p "$HISTORY"
TS=$(date +%Y%m%d-%H%M%S)
echo "config-deploy target=$TARGET dry_run=$DRY_RUN operator=$OPERATOR note=$CHANGE_NOTE"

if [ "$TARGET" = "test" ]; then
  CFG=$(resolve_test_config_path)
  echo "test config path=$CFG"
  # 同步一份到 stack，便于审计与后续切挂载
  mkdir -p "$STACK"
  echo "===== redacted diff ====="
  diff_redacted "$CFG" "$NEW"
  if [ "$DRY_RUN" = "true" ]; then
    echo "DRY_RUN: no write"
    echo "CONFIG_DEPLOY_OK dry_run=true target=test"
    exit 0
  fi
  BAK=""
  if [ -f "$CFG" ]; then
    BAK="$HISTORY/config.yaml.bak.${TS}.test"
    cp -a "$CFG" "$BAK"
    chmod 600 "$BAK"
    echo "backup=$BAK"
  fi
  prune_history "$HISTORY"
  write_config_atomic() {
    local dest="$1" src="$2"
    local tmp="${dest}.new.$$"
    cp "$src" "$tmp"
    if [ -f "$dest" ]; then
      chown --reference="$dest" "$tmp" 2>/dev/null || true
    else
      chown hadoop:hadoop "$tmp" 2>/dev/null || true
    fi
    chmod 600 "$tmp"
    mv -f "$tmp" "$dest"
  }
  write_config_atomic "$CFG" "$NEW"
  # 额外落一份到 stack（即使运行路径在 repo）
  write_config_atomic "$STACK/config.yaml" "$NEW" || true
  echo "wrote $CFG"
  # 只用当前镜像重启（不 compose build）
  if [ -f "$STACK/current-image" ]; then
    echo "current-image=$(tr -d '[:space:]' < "$STACK/current-image")"
  fi
  docker restart martechmng-be >/dev/null
  if ! wait_http_local; then
    echo "health failed; rolling back"
    docker logs --tail 40 martechmng-be || true
    if [ -n "${BAK:-}" ] && [ -f "$BAK" ]; then
      write_config_atomic "$CFG" "$BAK"
      docker restart martechmng-be >/dev/null || true
      wait_http_local || true
      echo "rolled back to $BAK"
    fi
    die "health check failed after config write"
  fi
  docker inspect martechmng-be --format 'image={{.Config.Image}} status={{.State.Status}}'
  echo "CONFIG_DEPLOY_OK target=test path=$CFG"
  exit 0
fi

# ---- prod ----
[ -f "$KEY" ] || die "missing prod ssh key: $KEY"
ssh_prod "test -d '$STACK' && mkdir -p '$STACK/config-history'"
REMOTE_CFG="$STACK/config.yaml"
# pull current for diff
ssh_prod "test -f '$REMOTE_CFG' && cat '$REMOTE_CFG' || true" > "$WORKDIR/online.yaml" || true
echo "===== redacted diff (prod) ====="
diff_redacted "$WORKDIR/online.yaml" "$NEW"
if [ "$DRY_RUN" = "true" ]; then
  echo "DRY_RUN: no write"
  echo "CONFIG_DEPLOY_OK dry_run=true target=prod"
  exit 0
fi

BAK_NAME="config.yaml.bak.${TS}.prod"
# stream new config + backup/write/restart remotely
ssh_prod "cat > /tmp/martech-config-incoming.yaml && chmod 600 /tmp/martech-config-incoming.yaml" < "$NEW"
ssh_prod "bash -s" <<REMOTE
set -euo pipefail
STACK='$STACK'
CFG='$REMOTE_CFG'
HIST="\$STACK/config-history"
BAK="\$HIST/$BAK_NAME"
mkdir -p "\$HIST"
if [ -f "\$CFG" ]; then
  cp -a "\$CFG" "\$BAK"
  chmod 600 "\$BAK"
  echo "backup=\$BAK"
fi
# prune
ls -1t "\$HIST"/config.yaml.bak.* 2>/dev/null | tail -n +$((KEEP_N+1)) | xargs -r rm -f || true
install -m 600 /tmp/martech-config-incoming.yaml "\$CFG"
rm -f /tmp/martech-config-incoming.yaml
if [ -f "\$STACK/current-image" ]; then
  echo "current-image=\$(tr -d '[:space:]' < "\$STACK/current-image")"
fi
# 优先 compose 重建当前镜像；否则 docker restart
if [ -f "\$STACK/docker-compose.yaml" ] && [ -f "\$STACK/current-image" ]; then
  cd "\$STACK"
  export MARTECH_IMAGE=\$(tr -d '[:space:]' < current-image)
  docker compose up -d --force-recreate --wait --wait-timeout 120
else
  docker restart martechmng-be >/dev/null
fi
REMOTE

if ! wait_http_prod; then
  echo "prod health failed; rolling back"
  ssh_prod "bash -s" <<REMOTE || true
set -euo pipefail
STACK='$STACK'
CFG='$REMOTE_CFG'
BAK="\$STACK/config-history/$BAK_NAME"
if [ -f "\$BAK" ]; then
  install -m 600 "\$BAK" "\$CFG"
  if [ -f "\$STACK/docker-compose.yaml" ] && [ -f "\$STACK/current-image" ]; then
    cd "\$STACK"
    export MARTECH_IMAGE=\$(tr -d '[:space:]' < current-image)
    docker compose up -d --force-recreate --wait --wait-timeout 120 || docker restart martechmng-be || true
  else
    docker restart martechmng-be || true
  fi
  echo "rolled back to \$BAK"
fi
REMOTE
  die "prod health check failed after config write"
fi

echo "CONFIG_DEPLOY_OK target=prod path=$REMOTE_CFG"
