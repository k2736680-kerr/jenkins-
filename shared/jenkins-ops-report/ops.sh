#!/bin/bash
# 固定动作（opsAction 用）：在目标机上看日志 / 健康检查 / 重启。不认识任何项目。
# 用法：bash -s -- <logs|health|restart> <PROJECT> <STACK_DIR> [LINES] [APP_LOG_DIR]
# APP_LOG_DIR：容器里的应用日志目录（PHP 默认 /var/www/html/storage/logs），有就再看最新的 *.log
# 只动 STACK_DIR 下这个 compose 项目的容器，不碰别的项目。
set -euo pipefail

ACTION="${1:?action}"
PROJECT="${2:?project}"
STACK_DIR="${3:?stack dir}"
LINES="${4:-200}"
APP_LOG_DIR="${5:-}"

log() { echo "[ops] $*"; }
die() { echo "[ops][ERROR] $*" >&2; exit 1; }

case "${LINES}" in
  ''|*[!0-9]*) die "LINES 只能是数字" ;;
esac
case "${APP_LOG_DIR}" in
  *[!A-Za-z0-9/_.-]*) die "APP_LOG_DIR 只能是普通路径" ;;
esac

if ! docker info >/dev/null 2>&1; then
  rt="/run/user/$(id -u)"
  if [ -S "${rt}/docker.sock" ]; then
    export XDG_RUNTIME_DIR="${rt}" DOCKER_HOST="unix://${rt}/docker.sock"
  fi
  docker info >/dev/null 2>&1 || die "docker 不可用（$(id -un)）"
fi

compose() {
  if docker compose version >/dev/null 2>&1; then
    docker compose --project-name "${PROJECT}" "$@"
  else
    docker-compose --project-name "${PROJECT}" "$@"
  fi
}

[ -f "${STACK_DIR}/docker-compose.yaml" ] || die "找不到 ${STACK_DIR}/docker-compose.yaml（这个环境还没部署过？）"
cd "${STACK_DIR}"

# 打印状态；有容器不在运行或 unhealthy 时返回 1
status() {
  local rows bad=0
  rows="$(compose ps -a --format '{{.Name}}|{{.State}}|{{.Health}}|{{.Status}}')"
  [ -n "${rows}" ] || { echo "没有容器"; return 1; }
  printf '%-32s %-10s %-10s %s\n' 容器 状态 健康 说明
  while IFS='|' read -r name state health st; do
    printf '%-32s %-10s %-10s %s\n' "${name}" "${state}" "${health:--}" "${st}"
    if [ "${state}" != "running" ] || [ "${health}" = "unhealthy" ]; then
      bad=1
    fi
  done <<< "${rows}"
  return "${bad}"
}

case "${ACTION}" in
  logs)
    log "project=${PROJECT} 最近 ${LINES} 行"
    echo "===== 容器输出（docker logs）"
    compose logs --no-color --timestamps --tail "${LINES}"
    if [ -n "${APP_LOG_DIR}" ]; then
      for c in $(compose ps --format '{{.Name}}'); do
        f="$(docker exec "${c}" sh -c "ls -1t ${APP_LOG_DIR}/*.log 2>/dev/null | head -1" 2>/dev/null || true)"
        if [ -n "${f}" ]; then
          echo "===== ${c} 应用日志 ${f}（最近 ${LINES} 行）"
          docker exec "${c}" tail -n "${LINES}" "${f}"
        fi
      done
    fi
    ;;
  health)
    if status; then log "HEALTH_OK"; else die "有容器不正常"; fi
    ;;
  restart)
    log "重启 project=${PROJECT}（stack=${STACK_DIR}）"
    compose restart
    for i in $(seq 1 24); do
      sleep 5
      if status >/dev/null 2>&1 && ! compose ps --format '{{.Health}}' | grep -q starting; then
        status
        log "RESTART_OK"
        exit 0
      fi
    done
    status || true
    die "重启后 120 秒内没有全部恢复"
    ;;
  *)
    die "未知动作 ${ACTION}"
    ;;
esac
