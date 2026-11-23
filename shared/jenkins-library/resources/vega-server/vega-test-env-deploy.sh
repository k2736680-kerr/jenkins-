#!/bin/bash
# PHP 语言模板的镜像发布。所有 PHP 项目共用这一份，项目差异只来自环境变量。
# 由 Jenkins SSH 到 deploy@主机执行（docker 组，无 sudo）。
#
# 顺序：拉镜像 →（MIGRATE=1）用新镜像对现有库迁表 → 成功才 compose up。
# 迁表失败不碰正在跑的容器。健康检查失败只回滚镜像，不回滚表。
# 库在应用容器外面（现有 MySQL / Redis 不搬）。连接信息在 ENV_FILE，权限 600。
# 不把 .env 直接挂给 www-data：只读挂到 /run/config/app.env，入口脚本以 root 复制进容器。
#
# /data/stacks/<project>/   Compose + .env(600) + current-image(600)
# /data/volumes/<project>/  持久数据
# /data/logs/<project>/     日志
set -euo pipefail

IMAGE="${IMAGE:?IMAGE is required}"
PROJECT="${PROJECT:-app}"
STACK="${STACK:-/data/stacks/${PROJECT}}"
VOLUME_ROOT="${VOLUME_ROOT:-/data/volumes/${PROJECT}}"
LOG_ROOT="${LOG_ROOT:-/data/logs/${PROJECT}}"
NAME="${CONTAINER_NAME:-${PROJECT}}"
PUBLISH_PORT="${PUBLISH_PORT:-8080}"
HEALTH_HOST="${HEALTH_HOST:-}"
HEALTH_PATH="${HEALTH_PATH:-/}"
PROXY_CONTAINER="${PROXY_CONTAINER:-}"
STATE="${STACK}/current-image"
ENV_FILE="${ENV_FILE:-${STACK}/.env}"
REGISTRY_HOST="${REGISTRY_HOST:-moyoung-ap-southeast-1.cr.volces.com}"
MIGRATE="${MIGRATE:-0}"
MIGRATE_CMD="${MIGRATE_CMD:-php artisan migrate --force}"
PROXY_PORT="${PROXY_PORT:-}"

echo "deploy project=${PROJECT} image=${IMAGE} port=${PUBLISH_PORT} migrate=${MIGRATE} user=$(id -un)"

if ! docker info >/dev/null 2>&1; then
  echo "ERROR: docker 不可用（需要 deploy 属于 docker 组，且没有 sudo）"
  id
  exit 1
fi

for d in "$STACK" "$VOLUME_ROOT" "$LOG_ROOT"; do
  [ -d "$d" ] || { echo "ERROR: 缺少目录 $d"; exit 1; }
done
mkdir -p \
  "${VOLUME_ROOT}/framework/cache" \
  "${VOLUME_ROOT}/framework/sessions" \
  "${VOLUME_ROOT}/framework/views" \
  "${VOLUME_ROOT}/bootstrap-cache" \
  "${LOG_ROOT}/app" \
  "${LOG_ROOT}/nginx"

[ -f "$ENV_FILE" ] || { echo "ERROR: 缺少 $ENV_FILE"; exit 1; }
[ -r "$ENV_FILE" ] || { echo "ERROR: 当前用户读不到 $ENV_FILE（应为 deploy:deploy 且模式 600）"; exit 1; }

if [ -n "${REGISTRY_PASSWORD:-}" ]; then
  echo "docker login ${REGISTRY_HOST} as ${REGISTRY_USER}"
  if printf '%s' "$REGISTRY_PASSWORD" | docker login "$REGISTRY_HOST" \
      --username "${REGISTRY_USER:?REGISTRY_USER is required}" --password-stdin >/dev/null 2>&1; then
    echo "login ok"
  else
    echo "ERROR: docker login 失败（凭据无效或已过期）"
    exit 1
  fi
else
  echo "WARN: 没有 REGISTRY_PASSWORD，跳过 login（依赖本机已有凭据）"
fi

# tag 每版唯一（<sha>-b<构建号>[-平台]），所以"本地已存在"就一定是这一版，直接复用。
# 只有本地没有时才拉；不再需要每次重下 635MB。
if [ "${SKIP_PULL:-0}" = "1" ]; then
  echo "skip pull (SKIP_PULL=1)"
elif docker image inspect "$IMAGE" >/dev/null 2>&1; then
  echo "image already local, reuse: ${IMAGE}"
  echo "image digest $(docker inspect -f '{{index .RepoDigests 0}}' "$IMAGE" 2>/dev/null || echo local-only)"
else
  echo "docker pull ${IMAGE}"
  # 认证失败会立刻返回；只是慢时给足时间。
  if ! timeout "${PULL_TIMEOUT:-900}" docker pull "$IMAGE"; then
    echo "ERROR: 拉取镜像失败或超时（${PULL_TIMEOUT:-900}s）"
    echo "       认证失败：在 $(hostname) 上以 $(id -un) 执行 docker login ${REGISTRY_HOST} 后重试"
    echo "       只是慢：加大 PULL_TIMEOUT 重跑"
    exit 1
  fi
  echo "image digest $(docker inspect -f '{{index .RepoDigests 0}}' "$IMAGE" 2>/dev/null || echo unknown)"
fi

PREV=""
if [ -f "$STATE" ]; then
  PREV=$(tr -d '[:space:]' < "$STATE" || true)
fi
echo "previous=${PREV:-none}"

# mode=copy：新镜像。入口脚本把 /run/config/app.env 复制成容器内 .env。
# mode=legacy：旧镜像没有这段入口逻辑，只能把 .env 挂到 Laravel 原来的路径。
write_compose() {
  local mode="$1"
  local env_mount
  if [ "$mode" = "legacy" ]; then
    env_mount="      - ${ENV_FILE}:/var/www/html/.env:ro"
  else
    env_mount="      - ${ENV_FILE}:/run/config/app.env:ro"
  fi
  cat > "${STACK}/docker-compose.yaml" <<YAML
services:
  app:
    image: \${APP_IMAGE}
    container_name: ${NAME}
    ports:
      - "${PUBLISH_PORT}:80"
    volumes:
${env_mount}
      - ${VOLUME_ROOT}/framework:/var/www/html/storage/framework
      - ${LOG_ROOT}/app:/var/www/html/storage/logs
      - ${VOLUME_ROOT}/bootstrap-cache:/var/www/html/bootstrap/cache
      - ${LOG_ROOT}/nginx:/var/log/nginx
    restart: unless-stopped
    extra_hosts:
      - "host.docker.internal:host-gateway"
    logging:
      driver: json-file
      options:
        max-size: "50m"
        max-file: "5"
YAML
}

cd "$STACK"
compose_up() {
  if docker compose version >/dev/null 2>&1; then
    docker compose up -d --force-recreate --remove-orphans
  elif command -v docker-compose >/dev/null 2>&1; then
    docker-compose up -d --force-recreate --remove-orphans
  else
    echo "ERROR: 需要 docker compose 插件或 docker-compose"
    exit 1
  fi
}

wait_http() {
  local code poll=0
  while [ "$poll" -lt 60 ]; do
    poll=$((poll + 1))
    code=$(curl -s -m 3 -o /dev/null -w '%{http_code}' \
      -H "Host: ${HEALTH_HOST}" "http://127.0.0.1:${PUBLISH_PORT}${HEALTH_PATH}" || true)
    echo "health poll=${poll} http=${code}"
    case "$code" in
      200|301|302) return 0 ;;
    esac
    if ! docker inspect -f '{{.State.Running}}' "$NAME" 2>/dev/null | grep -q true; then
      echo "container not running"
      docker logs --tail 50 "$NAME" || true
      return 1
    fi
    sleep 2
  done
  return 1
}

lock_env() {
  # 只在新容器已经自己复制过 .env、并且当前用户是文件属主时收紧。
  # 收紧放在健康检查之后，避免失败回滚到旧镜像时 www-data 读不到文件。
  if [ -O "$ENV_FILE" ]; then
    chmod 600 "$ENV_FILE" || true
    echo "env mode 600 ${ENV_FILE}"
  else
    echo "WARN: 不是 ${ENV_FILE} 的属主，未改权限"
  fi
}

# 用新镜像迁表，但不替换正在运行的容器。root 能读 600 的挂载文件，Laravel 自己解析引号和 ${}。
if [ "$MIGRATE" = "1" ]; then
  echo "migrate before switch: ${MIGRATE_CMD}"
  docker run --rm --network host --entrypoint bash \
    -v "${ENV_FILE}:/var/www/html/.env:ro" \
    -w /var/www/html \
    "$IMAGE" \
    -lc "$MIGRATE_CMD"
  echo "migrate ok"
else
  echo "migrate skipped"
fi

write_compose copy
export APP_IMAGE="$IMAGE"
echo "compose up"
compose_up

if [ -n "${PROXY_CONTAINER}" ] && docker inspect "$PROXY_CONTAINER" >/dev/null 2>&1; then
  docker exec "$PROXY_CONTAINER" bash -lc "cat > /etc/nginx/sites-enabled/${NAME} <<'NGX'
server {
    listen 80;
    server_name ${HEALTH_HOST};
    location / {
        proxy_pass http://172.17.0.1:${PUBLISH_PORT};
        proxy_http_version 1.1;
        proxy_set_header Host \$host;
        proxy_set_header X-Real-IP \$remote_addr;
        proxy_set_header X-Forwarded-For \$proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto \$scheme;
        proxy_read_timeout 300s;
        client_max_body_size 100m;
    }
    access_log off;
}
NGX
nginx -t && nginx -s reload
" && echo "proxy ${HEALTH_HOST} -> :${PUBLISH_PORT}" || echo "ERROR: proxy patch failed"
fi

wait_proxy() {
  if [ -z "${PROXY_PORT}" ] || [ -z "${PROXY_CONTAINER}" ]; then
    echo "proxy health skipped"
    return 0
  fi
  local code
  code=$(curl -s -m 3 -o /dev/null -w '%{http_code}' \
    -H "Host: ${HEALTH_HOST}" "http://127.0.0.1:${PROXY_PORT}${HEALTH_PATH}" || true)
  echo "proxy health port=${PROXY_PORT} http=${code}"
  case "$code" in
    200|301|302) return 0 ;;
  esac
  echo "ERROR: proxy health check failed"
  return 1
}

rollback_image() {
  echo "rollback to ${PREV} (schema is not reverted)"
  export APP_IMAGE="$PREV"
  write_compose copy
  compose_up
  if wait_http && wait_proxy; then
    printf '%s\n' "$PREV" > "$STATE"
    chmod 600 "$STATE" || true
    echo "ROLLBACK_OK previous=${PREV}"
    return 0
  fi
  echo "copy-style rollback failed; try legacy env mount"
  write_compose legacy
  compose_up
  if wait_http && wait_proxy; then
    printf '%s\n' "$PREV" > "$STATE"
    chmod 600 "$STATE" || true
    echo "ROLLBACK_OK previous=${PREV} mount=legacy"
    return 0
  fi
  return 1
}

if ! wait_http || ! wait_proxy; then
  echo "health check failed"
  docker logs --tail 80 "$NAME" || true
  if [ -n "$PREV" ] && [ "$PREV" != "$IMAGE" ]; then
    if ! rollback_image; then
      echo "ROLLBACK_FAILED"
    fi
  fi
  exit 1
fi

lock_env
printf '%s\n' "$IMAGE" > "$STATE"
chmod 600 "$STATE" || true
docker ps --filter "name=${NAME}" --format 'table {{.Names}}\t{{.Status}}\t{{.Image}}\t{{.Ports}}'
echo "DEPLOY_OK image=${IMAGE}"
