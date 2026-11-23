#!/bin/bash
# 部署脚本（定稿 2026-11-19 / r16 · 单容器）
#
# 由 Jenkins SSH 到 deploy@目标机执行。定稿要点：
#   1) 目标机可能是 rootless Docker → 自动探测 DOCKER_HOST
#   2) 迁表在切容器之前，用新镜像跑一次性容器；失败不切
#   3) 基础 compose 每次按模板重写；手改写 override
#   4) 单容器 app（nginx+php-fpm）；健康检查查 ${NAME} + HTTP
#   5) 失败只回滚镜像，库表不回滚
#   6) 日志走 stdout/stderr，不再使用 LOG_ROOT
#
# 环境变量（Jenkins 注入）：
#   IMAGE            必填  完整镜像名
#   PROJECT          默认 app
#   STACK            默认 /data/stacks/${PROJECT}
#   VOLUME_ROOT      默认 /data/volumes/${PROJECT}
#   PUBLISH_PORT     默认 8080。nginx 容器对外端口（映射到容器 80）
#   （日志走 stdout/stderr + Docker json-file，不再使用 LOG_ROOT）
#   HEALTH_HOST      健康检查的 Host 头（按域名路由时需要）
#   HEALTH_PATH      健康检查路径，默认 /
#   LEGACY_CONTAINERS 首次切双层方案时要清掉的老容器名，空格分隔（可留空）
#   ALLOW_NO_ROLLBACK 1 = 明确接受「升级失败后不自动回滚」（首次切换用）
#   MIGRATE          1/0
#   MIGRATE_CMD      默认 php artisan migrate --force
#   MIGRATE_NETWORK  默认 bridge；库在 127.0.0.1 时用 host
#   HOST_GATEWAY     宿主真实 IP（rootless 的 extra_hosts 用），留空则自动探测
#   REGISTRY_HOST / REGISTRY_USER / REGISTRY_PASSWORD
#   SKIP_PULL        1 = 不拉镜像（内网直传后使用）
set -euo pipefail

IMAGE="${IMAGE:?IMAGE is required}"
PROJECT="${PROJECT:-app}"
STACK="${STACK:-/data/stacks/${PROJECT}}"
VOLUME_ROOT="${VOLUME_ROOT:-/data/volumes/${PROJECT}}"
NAME="${CONTAINER_NAME:-${PROJECT}}"
HEALTH_HOST="${HEALTH_HOST:-}"
HEALTH_PATH="${HEALTH_PATH:-/}"
STATE="${STACK}/current-image"
PUBLISH_PORT="${PUBLISH_PORT:-8080}"
ENV_FILE="${ENV_FILE:-${STACK}/.env}"
REGISTRY_HOST="${REGISTRY_HOST:-moyoung-cn-guangzhou.cr.volces.com}"
MIGRATE="${MIGRATE:-0}"
MIGRATE_CMD="${MIGRATE_CMD:-php artisan migrate --force}"
HOST_GATEWAY="${HOST_GATEWAY:-}"

log() { echo "[deploy] $*"; }
die() { echo "[deploy][ERROR] $*" >&2; exit 1; }

# ---------------------------------------------------------------------------
# 0) Docker 连通性：rootless 与非 rootless 都覆盖
# ---------------------------------------------------------------------------
ensure_docker() {
  if docker info >/dev/null 2>&1; then
    log "docker ok (DOCKER_HOST=${DOCKER_HOST:-default socket})"
    return 0
  fi
  local uid rt
  uid="$(id -u)"
  rt="/run/user/${uid}"
  if [ -S "${rt}/docker.sock" ]; then
    export XDG_RUNTIME_DIR="${rt}"
    export DOCKER_HOST="unix://${rt}/docker.sock"
    docker info >/dev/null 2>&1 || die "rootless docker 存在但不可用（${DOCKER_HOST}）"
    log "docker ok (rootless, DOCKER_HOST=${DOCKER_HOST})"
    return 0
  fi
  die "docker 不可用：$(id -un) 不在 docker 组，也没有 rootless socket"
}

# 宿主真实 IP：给容器里的 host.docker.internal 与测试机反代用
detect_gateway() {
  if [ -n "${HOST_GATEWAY}" ]; then
    printf '%s' "${HOST_GATEWAY}"
    return
  fi
  # a) 默认路由的 src
  local gw
  gw="$(ip -4 route get 1.1.1.1 2>/dev/null | awk '{for(i=1;i<=NF;i++) if($i=="src"){print $(i+1); exit}}')"
  if [ -z "${gw}" ]; then
    # b) 退路：默认路由的网关地址
    gw="$(ip -4 route show default 2>/dev/null | awk '/default/{print $3; exit}')"
  fi
  if [ -z "${gw}" ]; then
    # c) 退路：第一个非 lo 的 IPv4
    gw="$(ip -4 -o addr show scope global 2>/dev/null | awk '{print $4}' | cut -d/ -f1 | head -1)"
  fi
  printf '%s' "${gw}"
}

ensure_docker
GW="$(detect_gateway)"
[ -n "${GW}" ] || die "无法探测宿主 IP，请显式传 HOST_GATEWAY"
log "deploy project=${PROJECT} image=${IMAGE} port=${PUBLISH_PORT} migrate=${MIGRATE} user=$(id -un) host_gateway=${GW}"

# ---------------------------------------------------------------------------
# 1) 目录
# ---------------------------------------------------------------------------
for d in "${STACK}" "${VOLUME_ROOT}"; do
  [ -d "${d}" ] || die "缺少目录 ${d}（先跑一次主机初始化）"
done
mkdir -p \
  "${VOLUME_ROOT}/framework/cache" \
  "${VOLUME_ROOT}/framework/sessions" \
  "${VOLUME_ROOT}/framework/views" \
  "${VOLUME_ROOT}/bootstrap-cache" \
  "${VOLUME_ROOT}/app-uploads" \
  "${VOLUME_ROOT}/uploads"

# uploads 是历史用户上传图片的落点（代码里 public_path('uploads')）。
# 首次部署时目录是空的，不能因此判定失败；但要显式告警，
# 否则页面能开、图片全 404，很容易漏查。
if [ -z "$(ls -A "${VOLUME_ROOT}/uploads" 2>/dev/null)" ]; then
  log "WARN: ${VOLUME_ROOT}/uploads 为空 —— 历史图片会 404"
  log "      如需迁入：rsync -a <旧站点>/public/uploads/ ${VOLUME_ROOT}/uploads/"
fi

[ -f "${ENV_FILE}" ] || die "缺少 ${ENV_FILE}"
[ -r "${ENV_FILE}" ] || die "读不到 ${ENV_FILE}（应为 deploy:deploy 600）"

# ---------------------------------------------------------------------------
# 2) 镜像：本地有就复用，没有才拉
# ---------------------------------------------------------------------------
if [ "${SKIP_PULL:-0}" = "1" ]; then
  log "skip pull (SKIP_PULL=1，内网直传场景)"
  docker image inspect "${IMAGE}" >/dev/null 2>&1 || die "本地没有 ${IMAGE}，SKIP_PULL 不成立"
elif docker image inspect "${IMAGE}" >/dev/null 2>&1; then
  log "image already local, reuse: ${IMAGE}"
else
  if [ -n "${REGISTRY_PASSWORD:-}" ]; then
    printf '%s' "${REGISTRY_PASSWORD}" | docker login "${REGISTRY_HOST}" \
      --username "${REGISTRY_USER:?REGISTRY_USER required}" --password-stdin >/dev/null \
      || die "docker login 失败"
    log "docker login ok"
  fi
  log "docker pull ${IMAGE}"
  timeout "${PULL_TIMEOUT:-900}" docker pull "${IMAGE}" \
    || die "拉取镜像失败/超时（认证或网速问题）"
fi

PREV=""
if [ -f "${STATE}" ]; then
  PREV="$(tr -d '[:space:]' < "${STATE}" || true)"
fi
log "previous=${PREV:-none}"

# 首次切双层方案：旧镜像的容器名/端口占用必须提前清掉，否则 compose 端口冲突
if [ -n "${LEGACY_CONTAINERS:-}" ]; then
  for c in ${LEGACY_CONTAINERS}; do
    if docker inspect "${c}" >/dev/null 2>&1; then
      log "remove legacy container ${c}"
      docker rm -f "${c}" >/dev/null 2>&1 || log "WARN: 删除 ${c} 失败"
    fi
  done
fi

# ---------------------------------------------------------------------------
# 3) compose：基础文件每次重写（自愈 + 模板升级传播）
#             override 文件只建一次，之后**永不触碰**
#
# 职责划分：
#   机器管 docker-compose.yaml            部署时按模板重新渲染，永远是模板的样子
#   人管   docker-compose.override.yaml   手改写这里，部署脚本看都不看
#   compose 会自动合并两个文件，override 优先级更高
#
# 为什么这么分：
#   - 基础文件重写 → 模板加了新挂载（比如 app-uploads），所有项目下次部署自动拿到
#   - override 不碰   → 你加的挂载/环境变量/端口，永远不会被发布冲掉
#   - 零新规则       → docker compose up -d 照旧能跑，不需要 --env-file 或包装脚本
# ---------------------------------------------------------------------------
TEMPLATE="${COMPOSE_TEMPLATE:-/tmp/docker-compose.tpl.yaml}"
COMPOSE="${STACK}/docker-compose.yaml"
OVERRIDE="${STACK}/docker-compose.override.yaml"

render_template() {
  local out="$1" img="$2"
  sed -e "s|__IMAGE__|${img}|g" \
      -e "s|__NAME__|${NAME}|g" \
      -e "s|__PUBLISH_PORT__|${PUBLISH_PORT}|g" \
      -e "s|__STACK__|${STACK}|g" \
      -e "s|__ENV_FILE__|${ENV_FILE}|g" \
      -e "s|__VOLUME_ROOT__|${VOLUME_ROOT}|g" \
      -e "s|__HOST_GATEWAY__|${GW}|g" \
      "${TEMPLATE}" > "$out"
}

# 首次部署时放一个带注释的空 override，让"该往哪写"一目了然
seed_override() {
  [ -f "${OVERRIDE}" ] && return 0
  cat > "${OVERRIDE}" <<'OVR'
# ═══════════════════════════════════════════════════════════════════
#  手改请写在这个文件里。部署脚本永远不会修改或删除它。
#
#  相邻的 docker-compose.yaml 是机器生成的，每次发布会被模板覆盖。
#  本文件（override）优先级更高，compose 会自动合并两者。
#
#  用法：
#      ssh deploy@<host>
#      cd /data/stacks/<项目>
#      vi docker-compose.override.yaml
#      docker compose config            # ← 先看合并结果，确认没写错
#      docker compose up -d --force-recreate
#
#  合并规则（compose 规范）：
#      • 标量（image / restart / user）     后者覆盖前者
#      • 环境变量 environment                逐个 key 合并
#      • 挂载 volumes                        追加（按容器路径去重）
#      • 端口 ports                          追加（按容器端口去重）
#      • 命令 command / entrypoint           整体替换
#
#  删不掉基础文件里的东西（override 只能加和改）。需要删请改模板走 PR。
# ═══════════════════════════════════════════════════════════════════
#
# 示例——给 app 加挂载 / 环境变量：
#
# services:
#   app:
#     volumes:
#       - /data/volumes/vega-server/uploads:/var/www/html/public/uploads
#     environment:
#       APP_DEBUG: "false"
#
# rootless 上 systemd 起不来时：
#
# services:
#   app:
#     privileged: true
OVR
  chmod 644 "${OVERRIDE}"
  log "已创建 override 模板：${OVERRIDE}"
  log "  手改请写这里，部署不覆盖"
}

# 重写基础文件。若发现有人在基础文件里手改过，先归档再覆盖。
write_compose() {
  local img="$1"
  [ -f "${TEMPLATE}" ] || die "缺少 compose 模板 ${TEMPLATE}"

  if [ -f "${COMPOSE}" ]; then
    # 检测：当前 compose 是否偏离"本应渲染出来的样子"
    render_template "${COMPOSE}.expect" "${img}"
    if ! diff -q "${COMPOSE}" "${COMPOSE}.expect" >/dev/null 2>&1; then
      log "检测到基础 compose 被手改过（与模板渲染结果不一致）"
      mkdir -p "${STACK}/.archive/compose" 2>/dev/null || true
      local ts
      ts="$(date '+%Y%m%d-%H%M%S')"
      cp -p "${COMPOSE}" "${STACK}/.archive/compose/${ts}-hand-edited.yaml" 2>/dev/null || true
      diff -u "${COMPOSE}" "${COMPOSE}.expect" \
        > "${STACK}/.archive/compose/${ts}-hand-edited.diff" 2>/dev/null || true
      log "  已归档到 .archive/compose/，随后按模板重写"
      log "  提醒：需要长期保留的手改请写 docker-compose.override.yaml"
      diff -u "${COMPOSE}" "${COMPOSE}.expect" 2>/dev/null | head -40 || true
      # 只留最近 ARCHIVE_KEEP 份，防止目录无限增长
      ls -1t "${STACK}/.archive/compose"/*-hand-edited.yaml 2>/dev/null \
        | tail -n +"$(( ${ARCHIVE_KEEP:-30} + 1 ))" | while read -r old; do
            rm -f "$old" "${old%.yaml}.diff" 2>/dev/null || true
          done
    fi
    rm -f "${COMPOSE}.expect"
  fi

  render_template "${COMPOSE}.tmp" "${img}"
  mv "${COMPOSE}.tmp" "${COMPOSE}"
  chmod 644 "${COMPOSE}"
  log "compose written: ${COMPOSE}"
}

compose_up() {
  cd "${STACK}"
  if docker compose version >/dev/null 2>&1; then
    docker compose up -d --force-recreate --remove-orphans
  elif command -v docker-compose >/dev/null 2>&1; then
    docker-compose up -d --force-recreate --remove-orphans
  else
    die "需要 docker compose 插件或 docker-compose"
  fi
}

# ---------------------------------------------------------------------------
# 健康检查（r16：单容器 app = nginx + php-fpm）
#
#   1) 容器 ${NAME} 在跑
#   2) HTTP 返回 200/301/302
# 进程级：镜像内 supervisor + fatal-watchdog；php-fpm 挂了容器会退出，
# 不会出现「容器还在、全站 502」却过健康检查的假绿。
# ---------------------------------------------------------------------------
wait_http() {
  local code poll=0 port
  port="${PUBLISH_PORT:-8080}"

  while [ "${poll}" -lt 60 ]; do
    poll=$((poll + 1))

    if [ "$(docker inspect -f '{{.State.Running}}' "${NAME}" 2>/dev/null || echo false)" != "true" ]; then
      log "health poll=${poll} 容器 ${NAME} 未运行"
      docker logs --tail 80 "${NAME}" 2>/dev/null || true
      return 1
    fi

    if [ -n "${HEALTH_HOST}" ]; then
      code=$(curl -s -m 5 -o /dev/null -w '%{http_code}' \
        -H "Host: ${HEALTH_HOST}" "http://127.0.0.1:${port}${HEALTH_PATH}" || true)
    else
      code=$(curl -s -m 5 -o /dev/null -w '%{http_code}' \
        "http://127.0.0.1:${port}${HEALTH_PATH}" || true)
    fi

    log "health poll=${poll} http=${code}"
    case "${code}" in 200|301|302) return 0 ;; esac
    sleep 2
  done
  return 1
}

wait_proxy() {
  return 0
}

# ---------------------------------------------------------------------------
# 4) 迁表：新镜像 + 一次性容器，在切容器之前
#    走默认 bridge（NAT 出网），能到 10.x 的 MySQL；
#    若 .env 里数据库指向 127.0.0.1（库和容器同机），改成 --network host
# ---------------------------------------------------------------------------
if [ "${MIGRATE}" = "1" ]; then
  log "migrate before switch: ${MIGRATE_CMD}"
  # 走默认 bridge（NAT 出网），能到 10.x 的 MySQL。
  # 若 .env 里库指向 127.0.0.1（库与应用同机），用 MIGRATE_NETWORK=host 覆盖。
  docker run --rm --network "${MIGRATE_NETWORK:-bridge}" --entrypoint bash \
    -v "${ENV_FILE}:/var/www/html/.env:ro" \
    -w /var/www/html \
    "${IMAGE}" \
    -lc "${MIGRATE_CMD}" || die "迁表失败：未切换容器，线上仍是 ${PREV:-旧版本}"
  log "migrate ok"
else
  log "migrate skipped"
fi

# ---------------------------------------------------------------------------
# 5) 起容器 + 健康检查
#    基础 compose 每次按模板重写；override 只建一次，之后不碰
# ---------------------------------------------------------------------------
seed_override
write_compose "${IMAGE}"
log "compose up"
compose_up

rollback_image() {
  log "rollback to ${PREV}（库表不回滚）"
  write_compose "${PREV}"
  compose_up
  wait_http && wait_proxy && return 0
  return 1
}

if ! wait_http || ! wait_proxy; then
  log "健康检查失败"
  docker logs --tail 120 "${NAME}" 2>/dev/null || true
  # 首次部署 / 上一版就是当前镜像 / 显式要求不回滚 —— 三种情况都不自动回滚
  if [ -z "${PREV}" ]; then
    log "ROLLBACK_SKIPPED：没有上一版记录（首次部署）"
  elif [ "${PREV}" = "${IMAGE}" ]; then
    log "ROLLBACK_SKIPPED：上一版就是当前镜像"
  elif [ "${ALLOW_NO_ROLLBACK:-0}" = "1" ]; then
    log "ROLLBACK_SKIPPED：ALLOW_NO_ROLLBACK=1，按约定不自动回滚，请人工处理"
  else
    rollback_image && log "ROLLBACK_OK ${PREV}" || log "ROLLBACK_FAILED"
  fi
  exit 1
fi

# ---------------------------------------------------------------------------
# 6) 收尾：.env 600、状态文件、日志
# ---------------------------------------------------------------------------
if [ -O "${ENV_FILE}" ]; then
  chmod 600 "${ENV_FILE}" && log "env mode 600"
fi
printf '%s\n' "${IMAGE}" > "${STATE}"
chmod 600 "${STATE}" 2>/dev/null || true

docker ps --filter "name=${NAME}" --format 'table {{.Names}}\t{{.Status}}\t{{.Image}}\t{{.Ports}}'
log "DEPLOY_OK image=${IMAGE} port=${PUBLISH_PORT}"
