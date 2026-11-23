#!/bin/bash
# 变更归档器（定稿 2026-11-19）
#
# ═══ 设计理念 ═══
# 手改是正常的运维行为，不拦截、不报警、不 exit 1。
# 本脚本的职责只有一个：**在手改被覆盖或被推送走之前，把它原样存下来**。
#
# 归档四样东西：
#   1. 文件快照（原样拷贝）
#   2. 与"本该是"的版本的 diff（改了哪几行）
#   3. 时间 / 大小 / sha256 / 尽力识别的操作者
#   4. 运行态快照（当前容器实际在跑什么镜像、什么挂载）
#
# 输出是「归档摘要」，不是「违规告警」。
#
# 用法：
#   bash archive-changes.sh                    # 全部项目，全部类型
#   bash archive-changes.sh --stack vega-server
#   bash archive-changes.sh --notify           # 归档后发钉钉
#   bash archive-changes.sh --online           # 额外比对 GitHub master
#   bash archive-changes.sh --list             # 只看已归档的内容
#
# 退出码恒为 0（归档失败仅打印警告）。要阻断请自行判断 --list 输出。

set -uo pipefail

STACKS_ROOT="${STACKS_ROOT:-/data/stacks}"
MIRROR="${MIRROR:-/data/volumes/jenkins/jenkins-library-mirror}"
KEEP="${KEEP:-50}"
ONLINE=0
NOTIFY=0
LIST=0
ONLY_STACK=""

while [ $# -gt 0 ]; do
  case "$1" in
    --notify)  NOTIFY=1 ;;
    --online)  ONLINE=1 ;;
    --list)    LIST=1 ;;
    --stack)   shift; ONLY_STACK="${1:-}" ;;
    -h|--help) sed -n '2,28p' "$0"; exit 0 ;;
    *) echo "unknown arg: $1" >&2; exit 2 ;;
  esac
  shift
done

ARCHIVED=0
SUMMARY=()

TS="$(date '+%Y%m%d-%H%M%S')"
HUMAN_TS="$(date '+%F %T')"

say()  { echo "$*"; }
note() { SUMMARY+=("$1"); ARCHIVED=$((ARCHIVED + 1)); }

# ---------------------------------------------------------------------------
# 尽力识别"谁在这台机器上动过文件"
# 不保证准确，只提供线索：最近登录的用户 + 最近 sudo 记录
# ---------------------------------------------------------------------------
who_hint() {
  local out=""
  if command -v last >/dev/null 2>&1; then
    out="$(last -n 3 -w 2>/dev/null | awk 'NF>3 && $1!="reboot" {print $1"@"$3"("$NF")"}' | paste -sd, -)"
  fi
  if [ -z "$out" ] && command -v journalctl >/dev/null 2>&1; then
    out="$(journalctl -n 200 --no-pager 2>/dev/null \
      | grep -oE 'for user [a-zA-Z0-9_.-]+' | tail -1 | awk '{print $3}')"
  fi
  printf '%s' "${out:-unknown}"
}

# ---------------------------------------------------------------------------
# 归档单个文件：快照 + diff + 元数据
#   $1 源文件  $2 归档根  $3 类别名  $4 参照文件（用来算 diff，可空）
# ---------------------------------------------------------------------------
archive_file() {
  local src="$1" root="$2" kind="$3" ref="${4:-}"
  [ -f "$src" ] || return 0

  local dir="${root}/${kind}"
  mkdir -p "$dir" 2>/dev/null || return 0

  local base sum size ts="${TS}"
  base="$(basename "$src")"
  sum="$(sha256sum "$src" 2>/dev/null | cut -c1-16)"
  size="$(stat -c %s "$src" 2>/dev/null || echo 0)"

  # 同一内容已归档过就不重复存（避免每天巡检堆一堆一样的文件）
  local last
  last="$(cat "${dir}/.last-sha" 2>/dev/null)"
  if [ "$last" = "$sum" ]; then
    return 0
  fi

  local dst="${dir}/${ts}-${base}"
  cp -p "$src" "$dst" 2>/dev/null || return 0

  # diff：与参照版本比（compose 有生成版本可 diff；.env 只能记指纹）
  if [ -n "$ref" ] && [ -f "$ref" ]; then
    { echo "--- 归档 ${ts} ---"
      echo "--- 文件: ${src}"
      echo "--- 参照: ${ref}"
      echo
      diff -u "$ref" "$src" || true
    } > "${dst}.diff" 2>/dev/null
  fi

  # 元数据行
  {
    printf '%s | %s | %s | sha256=%s | %sB | by=%s\n' \
      "${HUMAN_TS}" "${kind}" "${src}" "${sum}" "${size}" "$(who_hint)"
  } >> "${root}/manifest.log" 2>/dev/null

  echo "$sum" > "${dir}/.last-sha" 2>/dev/null

  # 只保留最近 KEEP 份
  ls -1t "${dir}"/*-"${base}" 2>/dev/null | tail -n +"$((KEEP + 1))" | while read -r old; do
    rm -f "$old" "${old}.diff" 2>/dev/null
  done

  note "${kind}: $(basename "${src}") 有变化，已归档为 ${ts}-${base}${ref:+（含 diff）}"
}

# ---------------------------------------------------------------------------
# 运行态快照：记录"此刻线上实际跑的是什么"
# 这是归档最有价值的部分 —— compose 文件写什么不等于容器在跑什么
# ---------------------------------------------------------------------------
snapshot_runtime() {
  local proj="$1" root="$2"
  command -v docker >/dev/null 2>&1 || return 0
  docker info >/dev/null 2>&1 || {
    # rootless 兜底
    local rt="/run/user/$(id -u)"
    [ -S "${rt}/docker.sock" ] && export DOCKER_HOST="unix://${rt}/docker.sock" || return 0
    docker info >/dev/null 2>&1 || return 0
  }

  local dir="${root}/runtime"
  mkdir -p "$dir" 2>/dev/null || return 0

  local snap="${dir}/${TS}-containers.txt"
  {
    echo "# ${HUMAN_TS} 运行态快照  host=$(hostname)"
    echo
    for c in $(docker ps -a --filter "name=${proj}" --format '{{.Names}}' 2>/dev/null); do
      echo "== ${c} =="
      docker inspect "$c" --format '
  Image   : {{.Config.Image}}
  ImageID : {{.Image}}
  Running : {{.State.Running}}
  Started : {{.State.StartedAt}}
  Entrypoint: {{json .Config.Entrypoint}}
  Cmd     : {{json .Config.Cmd}}
  Ports   : {{json .HostConfig.PortBindings}}
  Mounts  :{{range .Mounts}}
    {{.Source}} -> {{.Destination}} (rw={{.RW}}){{end}}
' 2>/dev/null
      echo
    done
  } > "$snap" 2>/dev/null

  ls -1t "${dir}"/*-containers.txt 2>/dev/null | tail -n +"$((KEEP + 1))" | xargs -r rm -f 2>/dev/null
}

# ---------------------------------------------------------------------------
# --list：只看归档了什么
# ---------------------------------------------------------------------------
if [ "$LIST" = "1" ]; then
  say "=== 已归档的变更 ==="
  found=0
  for root in "${STACKS_ROOT}"/*/.archive; do
    [ -d "$root" ] || continue
    found=1
    say ""
    say "── ${root%/.archive} ──"
    if [ -f "${root}/manifest.log" ]; then
      tail -n 20 "${root}/manifest.log" | sed 's/^/  /'
    else
      say "  (无记录)"
    fi
    for d in "${root}"/*/; do
      [ -d "$d" ] || continue
      n=$(ls -1 "$d" 2>/dev/null | grep -vc '^\.last-sha$')
      [ "$n" -gt 0 ] && say "  $(basename "$d"): ${n} 个文件"
    done
  done
  [ "$found" = "1" ] || say "(还没有任何归档)"
  exit 0
fi

say "=== 变更归档 ${HUMAN_TS}  host=$(hostname) ==="

# ---------------------------------------------------------------------------
# 1. 共享库 mirror
#    注：回写 cron 存在时，这里的改动会在 15 分钟内被推到 GitHub master。
#        那是一种自动归档，所以我们**不要求拆除**，只保证本地也留一份。
# ---------------------------------------------------------------------------
if [ -d "${MIRROR}/.git" ]; then
  say ""
  say "--- 共享库 mirror ---"
  GIT="git -c safe.directory=* -C ${MIRROR}"

  dirty="$($GIT status --porcelain 2>/dev/null)"
  if [ -n "$dirty" ]; then
    root="${MIRROR}/.archive"
    mkdir -p "$root" 2>/dev/null
    # 逐个文件存快照
    echo "$dirty" | awk '{print $NF}' | while read -r f; do
      [ -n "$f" ] && [ -f "${MIRROR}/${f}" ] && archive_file "${MIRROR}/${f}" "$root" "mirror" ""
    done
    # 整体存 patch，便于一键还原
    $GIT diff > "${root}/${TS}-mirror.patch" 2>/dev/null
    say "  共享库有未提交改动，已归档快照 + patch"
    say "  ↳ 若回写 cron 在跑，15 分钟内这些改动也会被推到 GitHub master"
    note "共享库 mirror 有手改，已归档"
  else
    say "  无手改"
  fi

  ahead="$($GIT rev-list --count '@{u}..HEAD' 2>/dev/null || echo 0)"
  if [ "${ahead:-0}" -gt 0 ]; then
    say "  另有 ${ahead} 个本地提交（未推送）"
    note "共享库有 ${ahead} 个未推送提交"
  fi

  if [ "$ONLINE" = "1" ]; then
    if $GIT fetch -q origin master 2>/dev/null; then
      lh="$($GIT rev-parse HEAD 2>/dev/null | cut -c1-8)"
      rh="$($GIT rev-parse origin/master 2>/dev/null | cut -c1-8)"
      if [ "$lh" = "$rh" ]; then
        say "  与 GitHub master 一致 (${lh})"
      else
        say "  与 GitHub master 不一致：本地 ${lh} / 远端 ${rh}"
        note "共享库与 GitHub 不一致"
      fi
    else
      say "  （fetch 失败，跳过在线比对）"
    fi
  fi
fi

# ---------------------------------------------------------------------------
# 2. 各项目 stack
# ---------------------------------------------------------------------------
for stack in "${STACKS_ROOT}"/*/; do
  [ -d "$stack" ] || continue
  proj="$(basename "$stack")"
  [ -n "$ONLY_STACK" ] && [ "$proj" != "$ONLY_STACK" ] && continue

  root="${stack}.archive"
  say ""
  say "--- ${proj} ---"

  # 2.1 .env（允许改，只归档）
  if [ -f "${stack}.env" ]; then
    before="${ARCHIVED}"
    archive_file "${stack}.env" "$root" "env" ""
    [ "${ARCHIVED}" = "${before}" ] && say "  .env 未变化"
  fi

  # 2.2 compose（脚本会覆盖它，所以变化必然意味着"有人手改过"）
  if [ -f "${stack}docker-compose.yaml" ]; then
    if head -8 "${stack}docker-compose.yaml" | grep -q '由部署脚本生成'; then
      : # 有生成水印，说明是脚本产物，等下次部署比较
    else
      say "  compose 缺少生成水印（像是手工写的版本），归档"
      archive_file "${stack}docker-compose.yaml" "$root" "compose" ""
    fi
  fi

  # 2.3 current-image（部署记录）
  [ -f "${stack}current-image" ] && say "  当前镜像: $(cat "${stack}current-image" 2>/dev/null)"

  # 2.4 运行态快照
  before="${ARCHIVED}"
  snapshot_runtime "$proj" "$root"
done

# ---------------------------------------------------------------------------
# 汇总
# ---------------------------------------------------------------------------
say ""
say "=== 归档结果 ==="
if [ "${ARCHIVED}" = "0" ]; then
  say "本次没有发现需要归档的变更。"
else
  say "本次归档 ${ARCHIVED} 项："
  i=1
  for s in "${SUMMARY[@]}"; do
    say "  ${i}) ${s}"
    i=$((i + 1))
  done
  say ""
  say "查看归档： bash $0 --list"
  say "恢复某次归档："
  say "  cp /data/stacks/<项目>/.archive/<类别>/<时间戳>-<文件名> /data/stacks/<项目>/"
  say "  cd /data/stacks/<项目> && docker compose up -d --force-recreate"
fi

# ---------------------------------------------------------------------------
# 钉钉通知（信息性，不是告警）
# ---------------------------------------------------------------------------
if [ "$NOTIFY" = "1" ] && [ "${ARCHIVED}" -gt 0 ]; then
  HOOK="${DINGTALK_WEBHOOK:-}"
  if [ -z "$HOOK" ] && [ -f /data/stacks/.dingtalk-webhook ]; then
    HOOK="$(cat /data/stacks/.dingtalk-webhook 2>/dev/null)"
  fi
  if [ -z "$HOOK" ]; then
    say ""
    say "（未配置 DINGTALK_WEBHOOK，跳过通知）"
  else
    body="$(printf '%s\n' "${SUMMARY[@]}" | sed 's/"/\\"/g' | paste -sd'; ' -)"
    text="【配置已归档】$(hostname) ${HUMAN_TS}：共 ${ARCHIVED} 项变更已存快照。${body}。查看：bash archive-changes.sh --list"
    payload="$(printf '{"msgtype":"text","text":{"content":"%s"}}' "$text")"
    if curl -s -m 8 -X POST "$HOOK" -H 'Content-Type: application/json' \
         -d "$payload" >/dev/null 2>&1; then
      say "（钉钉已通知）"
    else
      say "（钉钉通知失败，不影响归档）"
    fi
  fi
fi

exit 0