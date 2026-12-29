#!/bin/bash
# 通用部署脚本：不认识任何项目（Go / PHP / Node 共用）。由 imageDeploy 经 ssh 上传到目标机，在上传目录里执行。
# 所有输入来自同目录的 deploy.env（已 source）和同目录的文件：
#   docker-compose.yaml   compose 模板（含 __ 占位符，本脚本渲染）
#   health.txt            健康检查，每行 `容器名|running` 或 `容器名|http|宿主端口|路径|状态码(逗号分隔)|Host头(可空)`
#   files.txt             额外要放到目标机的文件，每行 `上传名|目标路径|权限`
#   pre-deploy.sh         切换前命令（可选）
#
# 环境变量：
#   IMAGE PROJECT STACK_DIR            必填
#   REQUIRE_FILES                      必须存在的宿主文件（空格分隔）
#   HEALTH_WAIT_SEC                    默认 120
#   PRE_DOCKER_ARGS PRE_NETWORK        切换前一次性容器的额外参数、网络（默认 bridge）
#   KEEP_IMAGES                        目标机上保留最近多少个本项目镜像，默认 3
#   REGISTRY_HOST REGISTRY_USER REGISTRY_PASSWORD   拉镜像登录（本地已有镜像则不用）
#   PUBLISH_PORT ENV_FILE VOLUME_ROOT   compose/health 占位符的值（PHP 用；Go 不传也没关系）
#
# 占位符（compose 与 health.txt 都渲染）：
#   __IMAGE__ 完整镜像名   __IMAGE_TAG__ 镜像 tag（SERVICE_VERSION 用）
#   __PUBLISH_PORT__ 宿主端口   __STACK__/__STACK_DIR__ 栈目录
#   __ENV_FILE__ .env 路径   __VOLUME_ROOT__ 持久卷根目录   __HOST_GATEWAY__ 宿主网关
set -euo pipefail

IMAGE="${IMAGE:?IMAGE is required}"
PROJECT="${PROJECT:?PROJECT is required}"
STACK_DIR="${STACK_DIR:?STACK_DIR is required}"
HERE="$(cd "$(dirname "$0")" && pwd)"
COMPOSE="${STACK_DIR}/docker-compose.yaml"
OVERRIDE="${STACK_DIR}/docker-compose.override.yaml"
STATE="${STACK_DIR}/current-image"
HEALTH_WAIT_SEC="${HEALTH_WAIT_SEC:-120}"
KEEP_IMAGES="${KEEP_IMAGES:-3}"
PUBLISH_PORT="${PUBLISH_PORT:-}"
ENV_FILE="${ENV_FILE:-${STACK_DIR}/.env}"
VOLUME_ROOT="${VOLUME_ROOT:-/data/volumes/$(basename "${STACK_DIR}")}"
HOST_GATEWAY="${HOST_GATEWAY:-}"
HEALTH="${HERE}/health.txt"
HEALTH_RENDERED="${HERE}/health.rendered.txt"

log() { echo "[deploy] $*"; }
die() { echo "[deploy][ERROR] $*" >&2; exit 1; }

# macOS 没有 timeout（coreutils 里叫 gtimeout），缺失时退化为直接执行
run_timeout() {
  local secs="$1"; shift
  if command -v timeout >/dev/null 2>&1; then timeout "$secs" "$@"
  elif command -v gtimeout >/dev/null 2>&1; then gtimeout "$secs" "$@"
  else "$@"
  fi
}

# --- 0) Docker：普通 Docker 或 rootless ---
ensure_docker() {
  if docker info >/dev/null 2>&1; then
    log "docker ok (DOCKER_HOST=${DOCKER_HOST:-default socket})"; return 0
  fi
  local uid rt
  uid="$(id -u)"; rt="/run/user/${uid}"
  if [ -S "${rt}/docker.sock" ]; then
    export XDG_RUNTIME_DIR="${rt}"
    export DOCKER_HOST="unix://${rt}/docker.sock"
    docker info >/dev/null 2>&1 || die "rootless docker 存在但不可用（${DOCKER_HOST}）"
    log "docker ok (rootless, DOCKER_HOST=${DOCKER_HOST})"; return 0
  fi
  die "docker 不可用：$(id -un) 不在 docker 组，也没有 rootless socket"
}

compose() {
  # 应用 .env 里可能有空的 COMPOSE_PROJECT_NAME，会把项目名刷成空；强制用 PROJECT
  if docker compose version >/dev/null 2>&1; then
    docker compose --project-name "${PROJECT}" "$@"
  elif command -v docker-compose >/dev/null 2>&1; then
    docker-compose --project-name "${PROJECT}" "$@"
  else
    die "需要 docker compose 插件或 docker-compose"
  fi
}

ensure_docker
log "project=${PROJECT} image=${IMAGE} stack=${STACK_DIR} user=$(id -un)"

# --- 1) 目录与必须存在的文件 ---
if [ ! -d "${STACK_DIR}" ]; then
  mkdir -p "${STACK_DIR}" || die "无法创建 ${STACK_DIR}（权限？）"
  log "created stack dir ${STACK_DIR}"
fi
for f in ${REQUIRE_FILES:-}; do
  [ -e "$f" ] || die "缺少必须的文件 ${f}"
  [ -r "$f" ] || die "读不到 ${f}"
  case "$f" in
    */.env|.env)
      perm="$(stat -c %a "$f" 2>/dev/null || stat -f %Lp "$f")"
      [ "$perm" = "600" ] || die "${f} 权限是 ${perm}，必须是 600"
      ;;
  esac
done
if [ -n "${OPTIONAL_MISSING:-}" ] && [ -f "${STACK_DIR}/.env" ]; then
  while IFS= read -r missing; do
    [ -n "${missing}" ] || continue
    if grep -F -q -- "${missing}" "${STACK_DIR}/.env"; then
      die ".env 引用了不存在的文件 ${missing}。本次不挂载，也不能让 Docker 把这个路径建成目录"
    fi
  done <<EOF
${OPTIONAL_MISSING}
EOF
fi

# 预检 .env / config.yaml 里的外部 *_ENDPOINT 连通性，拦截云 VPC 内网域名（如 *.ivolces.com）带病上线
check_endpoints_in_file() {
  local f="$1" key val url host rc=0
  [ -f "$f" ] || return 0
  command -v curl >/dev/null 2>&1 || return 0
  local is_yaml=0
  case "$f" in *.yaml|*.yml) is_yaml=1 ;; esac

  while IFS='|' read -r key val; do
    [ -n "$key" ] || continue
    [ -n "$val" ] || continue
    case "$val" in
      true|false|TRUE|FALSE|null|~|*'${'*|*'__'*) continue ;;
    esac
    url=""
    case "$val" in
      http://*|https://*|HTTP://*|HTTPS://*) url="$val" ;;
      *.*)
        if printf '%s' "$val" | grep -qE '^[A-Za-z0-9.-]+(:[0-9]+)?$'; then
          url="https://${val}"
        fi
        ;;
    esac
    [ -n "$url" ] || continue
    host="${url#*://}"
    host="${host%%/*}"
    host="${host##*@}"
    host="${host%%:*}"
    case "$host" in
      ''|localhost|127.0.0.1|0.0.0.0|host.docker.internal) continue ;;
      *.*) ;;
      *) continue ;;
    esac

    rc=0
    curl -sS --connect-timeout 4 --max-time 6 -o /dev/null "$url" >/dev/null 2>&1 || rc=$?
    if [ "$rc" -ne 0 ]; then
      case "$host" in
        *.ivolces.com|*-internal.aliyuncs.com|*-vpc.aliyuncs.com|100.64.*)
          die "DEPLOY_FAILED: ${f} 中 ${key}=${val} 为不可达的云内网 Endpoint（请改用公网域名，如去掉 ivolces / -internal）"
          ;;
        *)
          die "DEPLOY_FAILED: ${f} 中 ${key}=${val} 无法连通（curl exit=${rc}，请检查域名或网络）"
          ;;
      esac
    fi
  done <<EOF
$(awk -v is_yaml="$is_yaml" '
function trim(s) { gsub(/^[ \t\r]+|[ \t\r]+$/, "", s); return s }
function unquote(s,   q, idx) {
  s = trim(s)
  q = substr(s, 1, 1)
  if (q == "\"" || q == "\x27") {
    s = substr(s, 2)
    idx = index(s, q)
    if (idx > 0) return trim(substr(s, 1, idx - 1))
    return trim(s)
  }
  sub(/[ \t]+#.*$/, "", s)
  return trim(s)
}
/^[ \t]*#/ || /^[ \t]*$/ { next }
{
  line = $0
  sub(/\r$/, "", line)
  if (is_yaml == 1) {
    if (match(line, /^[ \t]*([A-Za-z0-9_]*_)?[Ee][Nn][Dd][Pp][Oo][Ii][Nn][Tt][ \t]*:[ \t]*(.*)$/)) {
      pos = index(line, ":")
      k = trim(substr(line, 1, pos - 1))
      v = unquote(substr(line, pos + 1))
    } else {
      next
    }
  } else {
    sub(/^[ \t]*export[ \t]+/, "", line)
    pos = index(line, "=")
    if (pos <= 1) next
    k = trim(substr(line, 1, pos - 1))
    v = unquote(substr(line, pos + 1))
    if (k !~ /^[A-Za-z0-9_]+$/) next
  }
  kl = tolower(k)
  if (kl != "endpoint" && kl !~ /_endpoint$/) next
  if (kl ~ /_use_path_style_endpoint$/ || kl ~ /^otel_/ || kl ~ /_(private|internal)_endpoint$/) next
  if (v != "") print k "|" v
}
' "$f")
EOF
}

_checked_ep_files=" "
for _ep_f in "${ENV_FILE}" ${REQUIRE_FILES:-}; do
  [ -f "${_ep_f}" ] || continue
  case "${_checked_ep_files}" in *" ${_ep_f} "*) continue ;; esac
  _checked_ep_files="${_checked_ep_files}${_ep_f} "
  check_endpoints_in_file "${_ep_f}"
done

# --- 2) 额外文件 ---
if [ -s "${HERE}/files.txt" ]; then
  while IFS='|' read -r name dst mode; do
    [ -n "${name}" ] || continue
    mkdir -p "$(dirname "${dst}")"
    install -m "${mode:-644}" "${HERE}/${name}" "${dst}"
    log "file installed: ${dst} (${mode:-644})"
  done < "${HERE}/files.txt"
fi

# --- 3) 镜像：本地有就复用，没有才登录、拉取、退出登录 ---
if docker image inspect "${IMAGE}" >/dev/null 2>&1; then
  log "image already local, reuse: ${IMAGE}"
else
  if [ -z "${REGISTRY_PASSWORD:-}" ] && [ -s "${HERE}/registry.pass" ]; then
    REGISTRY_USER="$(cat "${HERE}/registry.user")"
    REGISTRY_PASSWORD="$(cat "${HERE}/registry.pass")"
  fi
  # DNS/网络瞬态重试（worker 上 systemd-resolved 偶发超时）
  retry_cmd() {
    label=$1; max=$2; base=$3; shift 3
    [ "${1-}" = "--" ] && shift
    n=1
    while :; do
      if "$@"; then
        return 0
      fi
      if [ "$n" -ge "$max" ]; then
        echo "ERROR: ${label} failed after ${max} attempts" >&2
        return 1
      fi
      sleep_sec=$((base * n))
      log "WARN: ${label} failed (attempt ${n}/${max}), sleep ${sleep_sec}s then retry"
      sleep "$sleep_sec"
      n=$((n + 1))
    done
  }
  # 独立 DOCKER_CONFIG，避免同机多部署互相 docker logout 弄掉凭据
  export DOCKER_CONFIG
  # Mac 备用机用 docker context（如 colima）；换登录文件前先记下真实地址，否则会去找不存在的 /var/run/docker.sock
  if [ -z "${DOCKER_HOST:-}" ]; then
    DOCKER_HOST="$(docker context inspect --format '{{.Endpoints.docker.Host}}' 2>/dev/null || true)"
    if [ -n "${DOCKER_HOST}" ]; then export DOCKER_HOST; else unset DOCKER_HOST; fi
  fi
  DOCKER_CONFIG="$(mktemp -d)"
  _dcfg_cleanup() {
    [ -n "${REGISTRY_PASSWORD:-}" ] && [ -n "${REGISTRY_HOST:-}" ] && \
      docker logout "${REGISTRY_HOST}" >/dev/null 2>&1 || true
    rm -rf "${DOCKER_CONFIG:-}"
    unset DOCKER_CONFIG || true
  }
  trap '_dcfg_cleanup' EXIT
  if [ -n "${REGISTRY_PASSWORD:-}" ]; then
    docker_login_one() {
      printf '%s' "${REGISTRY_PASSWORD}" | docker login "${REGISTRY_HOST:?REGISTRY_HOST required}" \
        --username "${REGISTRY_USER:?REGISTRY_USER required}" --password-stdin >/dev/null
    }
    retry_cmd "docker login ${REGISTRY_HOST}" 5 5 -- docker_login_one || die "docker login 失败"
  fi
  log "docker pull ${IMAGE}"
  retry_cmd "docker pull ${IMAGE}" 5 5 -- \
    run_timeout "${PULL_TIMEOUT:-900}" docker pull "${IMAGE}" || die "拉取镜像失败/超时（认证或网速问题）"
  _dcfg_cleanup
  trap - EXIT
fi

# --- 3.1) 额外业务镜像（多服务仓） ---
if [ -n "${EXTRA_IMAGES:-}" ]; then
  while IFS='|' read -r _ph _ex_img; do
    [ -n "${_ex_img}" ] || continue
    if docker image inspect "${_ex_img}" >/dev/null 2>&1; then
      log "extra image already local, reuse: ${_ex_img}"
    else
      _ex_host="${_ex_img%%/*}"
      if [ -z "${REGISTRY_PASSWORD:-}" ] && [ -s "${HERE}/registry.pass" ]; then
        REGISTRY_USER="$(cat "${HERE}/registry.user")"
        REGISTRY_PASSWORD="$(cat "${HERE}/registry.pass")"
      fi
      DOCKER_CONFIG="$(mktemp -d)"
      export DOCKER_CONFIG
      if [ -n "${REGISTRY_PASSWORD:-}" ]; then
        printf '%s' "${REGISTRY_PASSWORD}" | docker login "${_ex_host}" \
          --username "${REGISTRY_USER:?REGISTRY_USER required}" --password-stdin >/dev/null || die "docker login ${_ex_host} 失败"
      fi
      log "docker pull ${_ex_img}"
      docker pull "${_ex_img}" || die "拉取镜像 ${_ex_img} 失败"
      docker logout "${_ex_host}" >/dev/null 2>&1 || true
      rm -rf "${DOCKER_CONFIG}"
      unset DOCKER_CONFIG || true
    fi
  done <<EOF
${EXTRA_IMAGES}
EOF
fi

PREV=""
[ -f "${STATE}" ] && PREV="$(tr -d '[:space:]' < "${STATE}" || true)"
log "previous=${PREV:-none}"

# --- 4) 切换前命令：用新镜像跑一次，失败就不切换 ---
if [ -s "${HERE}/pre-deploy.sh" ]; then
  log "pre-deploy: $(head -c 200 "${HERE}/pre-deploy.sh" | tr '\n' ' ')"
  # shellcheck disable=SC2086
  docker run --rm --network "${PRE_NETWORK:-bridge}" --entrypoint /bin/sh ${PRE_DOCKER_ARGS:-} \
    -v "${HERE}/pre-deploy.sh:/pre-deploy.sh:ro" "${IMAGE}" /pre-deploy.sh \
    || die "切换前命令失败：未切换容器，线上仍是 ${PREV:-旧版本}"
  log "pre-deploy ok"
fi

# --- 5) compose：基础文件每次重写；override 只建一次，之后不碰 ---
seed_override() {
  [ -f "${OVERRIDE}" ] && return 0
  local alt
  for alt in "${STACK_DIR}/docker-compose.override.yml" "${STACK_DIR}/compose.override.yaml" "${STACK_DIR}/compose.override.yml"; do
    if [ -f "${alt}" ]; then
      log "检测到已有 override：${alt}，不重复创建 ${OVERRIDE}"
      return 0
    fi
  done
  cat > "${OVERRIDE}" <<'OVR'
# 手改请写在这个文件里。部署脚本永远不会修改或删除它。
# 相邻的 docker-compose.yaml 来自业务仓，流水线注入镜像/端口后每次发布覆盖；本文件优先级更高。
# 改完先看合并结果：docker compose config
# 合并规则：标量后者覆盖；environment 逐 key 合并；volumes/ports 追加；command/entrypoint 整体替换。
# 只能加和改，不能删。结构变更请改业务仓 docker/docker-compose.yaml。
OVR
  chmod 644 "${OVERRIDE}"
  log "已创建 override：${OVERRIDE}"
}

# 渲染：$1=镜像名（回滚时传上一版），stdin → stdout
# 两种写法都支持（以业务仓 compose 为准，原样部署，只钉死下面这些值）：
#   1) 占位符：__IMAGE__ __IMAGE_TAG__ __GIT_SHA__ __NAME__ __PUBLISH_PORT__ __STACK__/__STACK_DIR__
#      __ENV_FILE__ __VOLUME_ROOT__ __HOST_GATEWAY__
#   2) 同事的新写法：${IMAGE} / ${IMAGE:-…}、<本项目仓库>:latest、${STACK_DIR} / ${STACK_DIR:-…}、
#      ${HOST_PORT} / ${HOST_PORT:-…}、SERVICE_VERSION: "…"
#   目标机文件里写的是钉死后的值：人手动 docker compose up 也是这一版；回滚用上一版镜像再渲染一次。
#   写死的正式端口由 imageDeploy.groovy 按环境替换（只有它知道正式口）。
render() {
  local image="$1" tag="${1##*:}" repo="${1%:*}" sha7 repo_re
  sha7="${tag%%-*}"
  repo_re="$(printf '%s' "${repo}" | sed -e 's/[][\.*^$#]/\\&/g')"
  sed -E \
      -e "s#__IMAGE__#${image}#g" \
      -e "s#__IMAGE_TAG__#${tag}#g" \
      -e "s#__GIT_SHA__#${sha7}#g" \
      -e "s#__NAME__#${PROJECT}#g" \
      -e "s#__PUBLISH_PORT__#${PUBLISH_PORT}#g" \
      -e "s#__STACK_DIR__#${STACK_DIR}#g" \
      -e "s#__STACK__#${STACK_DIR}#g" \
      -e "s#__ENV_FILE__#${ENV_FILE}#g" \
      -e "s#__VOLUME_ROOT__#${VOLUME_ROOT}#g" \
      -e "s#__HOST_GATEWAY__#${HOST_GATEWAY}#g" \
      -e "s#\\$\\{IMAGE(:-[^}]*)?\\}#${image}#g" \
      -e "s#(^|[[:space:]\"'=])${repo_re}:latest([\"'[:space:]]|\$)#\\1${image}\\2#g" \
      -e "s#\\$\\{STACK_DIR(:-[^}]*)?\\}#${STACK_DIR}#g" \
      -e "s#\\$\\{HOST_PORT(:-[^}]*)?\\}#${PUBLISH_PORT}#g" \
      -e "s#^([[:space:]]*SERVICE_VERSION:[[:space:]]*)\"[^\"]*\"#\\1\"${sha7}\"#" \
  | {
    if [ -n "${EXTRA_IMAGES:-}" ]; then
      _buf="$(cat)"
      while IFS='|' read -r _ph _ex_img; do
        [ -n "${_ph}" ] || continue
        _buf="$(printf '%s\n' "${_buf}" | sed -e "s#${_ph}#${_ex_img}#g")"
      done <<EOF
${EXTRA_IMAGES}
EOF
      printf '%s\n' "${_buf}"
    else
      cat
    fi
  }
}

# 回滚时用上一版镜像名再渲染一次。compose 与 health.txt 共用 render。
write_compose() {
  local image="$1" src="$2" ts
  if [ -f "${COMPOSE}" ] && [ -f "${STACK_DIR}/.last-generated.yaml" ] \
     && ! diff -q "${COMPOSE}" "${STACK_DIR}/.last-generated.yaml" >/dev/null 2>&1; then
    ts="$(date '+%Y%m%d-%H%M%S')"
    mkdir -p "${STACK_DIR}/.archive/compose"
    cp -p "${COMPOSE}" "${STACK_DIR}/.archive/compose/${ts}-hand-edited.yaml"
    log "基础 compose 被手改过，已归档到 .archive/compose/，随后按流水线生成的重写（手改请写 override）"
    ls -1t "${STACK_DIR}/.archive/compose"/*-hand-edited.yaml 2>/dev/null | tail -n +31 | xargs -r rm -f
  fi
  render "${image}" < "${src}" > "${COMPOSE}.tmp"
  mv "${COMPOSE}.tmp" "${COMPOSE}"
  chmod 644 "${COMPOSE}"
  cp -p "${COMPOSE}" "${STACK_DIR}/.last-generated.yaml"
  log "compose written: ${COMPOSE}"
}

# --- 6) 健康检查 ---
# health.txt 里的占位符同样渲染（PHP 习惯写 __PUBLISH_PORT__）
if [ -s "${HEALTH}" ] && grep -q '__' "${HEALTH}"; then
  render "${IMAGE}" < "${HEALTH}" > "${HEALTH_RENDERED}"
  HEALTH="${HEALTH_RENDERED}"
  log "health.txt rendered"
fi

check_one() {
  local line="$1" name kind port path codes host code
  case "${line}" in ''|'#'*) return 0 ;; esac
  IFS='|' read -r name kind port path codes host <<< "${line}"
  if [ "$(docker inspect -f '{{.State.Running}}' "${name}" 2>/dev/null || echo false)" != "true" ]; then
    echo "container ${name} not running"; return 1
  fi
  [ "${kind}" = "running" ] && return 0
  if [ -n "${host}" ]; then
    code=$(curl -s -m 5 -o /dev/null -w '%{http_code}' -H "Host: ${host}" "http://127.0.0.1:${port}${path}" || true)
  else
    code=$(curl -s -m 5 -o /dev/null -w '%{http_code}' "http://127.0.0.1:${port}${path}" || true)
  fi
  case ",${codes}," in *",${code},"*) return 0 ;; esac
  echo "${name} http=${code} (want ${codes})"; return 1
}

wait_healthy() {
  [ -s "${HEALTH}" ] || return 0
  local deadline=$(( $(date +%s) + HEALTH_WAIT_SEC )) poll=0 bad line msg
  while [ "$(date +%s)" -lt "${deadline}" ]; do
    poll=$((poll + 1)); bad=""
    while IFS= read -r line; do
      case "${line}" in ''|'#'*) continue ;; esac
      msg="$(check_one "${line}")" || bad="${bad}${msg}; "
    done < "${HEALTH}"
    if [ -z "${bad}" ]; then log "health ok (poll=${poll})"; return 0; fi
    log "health poll=${poll}: ${bad}"
    sleep 3
  done
  return 1
}

show_logs() {
  while IFS='|' read -r name _; do
    case "${name}" in ''|'#'*) continue ;; esac
    echo "--- logs ${name}"; docker logs --tail 80 "${name}" 2>&1 || true
  done < "${HEALTH}"
}

# 发布前自检（合并 override 后）：语法、本项目镜像都是 $1、健康检查的容器都在。失败就不切换。
verify_compose() {
  local want="$1" repo="${1%:*}" out bad="" img name ovr=""
  for cand in docker-compose.override.yaml docker-compose.override.yml compose.override.yaml compose.override.yml; do
    if [ -f "${cand}" ]; then ovr="${cand}"; break; fi
  done
  if [ -n "${ovr}" ]; then
    log "compose override detected: ${ovr}"
  else
    log "compose override: none"
  fi
  out="$(compose config 2>&1)" || die "DEPLOY_FAILED: compose 语法错误：$(printf '%s' "${out}" | tail -3 | tr -s '[:space:]' ' ')"
  while IFS= read -r img; do
    case "${img}" in
      "${repo}:"*|"${repo}") [ "${img}" = "${want}" ] || bad="${bad} ${img}" ;;
    esac
  done <<EOF
$(printf '%s\n' "${out}" | sed -n -E 's/^[[:space:]]+image:[[:space:]]*["'\'']?([^"'\'' ]+)["'\'']?[[:space:]]*$/\1/p')
EOF
  [ -z "${bad}" ] || die "DEPLOY_FAILED: 合并 override 后镜像不是本次的 ${want}：${bad}（多半是 docker-compose.override.yaml 里写了 image，删掉它）"
  if [ -s "${HEALTH}" ]; then
    while IFS='|' read -r name _; do
      case "${name}" in ''|'#'*) continue ;; esac
      printf '%s\n' "${out}" | grep -q -E "^[[:space:]]+container_name:[[:space:]]*[\"']?${name}[\"']?[[:space:]]*$" \
        || die "DEPLOY_FAILED: 健康检查的容器 ${name} 在 compose 里没有（container_name 要和任务里 services[].container 一致）"
    done < "${HEALTH}"
  fi
  log "compose verified: image=${want}"
}

# 本项目镜像的容器缺 SERVICE_VERSION：只 WARN，不失败（Linux / macOS 通用）
warn_missing_service_version() {
  local want="$1" repo="${1%:*}" cid name img
  while IFS= read -r cid; do
    [ -n "${cid}" ] || continue
    img="$(docker inspect -f '{{.Config.Image}}' "${cid}" 2>/dev/null || true)"
    case "${img}" in
      "${want}"|"${repo}:"*) ;;
      *) continue ;;
    esac
    name="$(docker inspect -f '{{.Name}}' "${cid}" 2>/dev/null | sed 's#^/##')"
    if ! docker inspect -f '{{range .Config.Env}}{{println .}}{{end}}' "${cid}" 2>/dev/null \
         | grep -q '^SERVICE_VERSION='; then
      log "WARN: 容器 ${name} 没有 SERVICE_VERSION（业务仓 compose 每个本项目镜像服务应写 SERVICE_VERSION: \"__GIT_SHA__\"）"
    fi
  done <<EOF
$(docker ps -aq --filter "label=com.docker.compose.project=${PROJECT}" 2>/dev/null || true)
EOF
}

seed_override
write_compose "${IMAGE}" "${HERE}/docker-compose.yaml"
cd "${STACK_DIR}"
verify_compose "${IMAGE}"
log "compose up"
compose up -d --force-recreate --remove-orphans
warn_missing_service_version "${IMAGE}"

if ! wait_healthy; then
  log "健康检查失败"
  show_logs
  if [ -z "${PREV}" ]; then
    log "ROLLBACK_SKIPPED：没有上一版记录（首次部署）"
  elif [ "${PREV}" = "${IMAGE}" ]; then
    log "ROLLBACK_SKIPPED：上一版就是当前镜像"
  else
    log "rollback to ${PREV}（不动数据库）"
    write_compose "${PREV}" "${HERE}/docker-compose.yaml"
    verify_compose "${PREV}"
    compose up -d --force-recreate --remove-orphans
    warn_missing_service_version "${PREV}"
    if wait_healthy; then log "ROLLBACK_OK ${PREV}"; else log "ROLLBACK_FAILED"; fi
  fi
  exit 1
fi

# --- 7) 收尾：记录本次镜像，清理旧镜像 ---
printf '%s\n' "${IMAGE}" > "${STATE}"
chmod 600 "${STATE}" 2>/dev/null || true

repo="${IMAGE%:*}"
n=0
for old in $(docker images --format '{{.Repository}}:{{.Tag}}' --filter "reference=${repo}:*" 2>/dev/null); do
  n=$((n + 1))
  [ "${n}" -le "${KEEP_IMAGES}" ] && continue
  [ "${old}" = "${IMAGE}" ] || [ "${old}" = "${PREV}" ] && continue
  docker rmi "${old}" >/dev/null 2>&1 && log "removed old image ${old}" || true
done

docker ps --filter "label=com.docker.compose.project=$(basename "${STACK_DIR}")" --format 'table {{.Names}}\t{{.Status}}\t{{.Image}}\t{{.Ports}}' || true
log "DEPLOY_OK image=${IMAGE}"
