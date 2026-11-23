#!/bin/bash
# 目标机一次性初始化（定稿 2026-11-19）——须 root
#
# 做五件事：
#   1) 建 deploy 账号（无 sudo，docker 组）
#   2) 建 /data 四棵树 + 项目目录
#   3) 目录属主统一 deploy（容器内 root 经 rootless 映射为 deploy）
#   4) .env 落位并 600
#   5) 把现有运维账号的 authorized_keys 同步给 deploy，让 Jenkins 密钥先打通
#
# 用法：sudo bash host-init.sh <PROJECT> [AUTH_FROM_USER]
#   sudo bash host-init.sh vega-server kerr
set -euo pipefail

if [ "$(id -u)" -ne 0 ]; then
  echo "must run as root" >&2
  exit 1
fi

PROJECT="${1:?用法: host-init.sh <PROJECT> [AUTH_FROM_USER]}"
AUTH_FROM="${2:-}"
BASE=/data

echo "=== 1. deploy 账号 ==="
if ! id deploy >/dev/null 2>&1; then
  useradd -m -d /home/deploy -s /bin/bash -U deploy
  chmod 750 /home/deploy
  echo "created user deploy"
else
  echo "deploy exists"
fi
passwd -l deploy >/dev/null 2>&1 || true

echo "=== 2. docker 访问 ==="
if [ -S "/run/user/$(id -u deploy)/docker.sock" ]; then
  echo "检测到 rootless docker（deploy uid=$(id -u deploy)），不需要 docker 组"
  loginctl enable-linger deploy 2>/dev/null && echo "已 enable-linger deploy（重启后 socket 自动在）" \
    || echo "WARN: enable-linger 失败，重启后 rootless socket 可能不存在"
else
  groupadd -f docker
  usermod -aG docker deploy
  echo "已加入 docker 组（普通 dockerd）"
fi

echo "=== 3. 目录树 ==="
mkdir -p "${BASE}"/{stacks,volumes,logs,models,backups}
chown root:root "${BASE}"
chmod 755 "${BASE}"
for d in stacks volumes logs models backups; do
  chown deploy:deploy "${BASE}/${d}"
  chmod 755 "${BASE}/${d}"
done

# 应用/nginx 日志走 stdout/stderr → Docker → OTel，不再建 /data/logs/<项目>/
mkdir -p \
  "${BASE}/stacks/${PROJECT}" \
  "${BASE}/volumes/${PROJECT}/framework/cache" \
  "${BASE}/volumes/${PROJECT}/framework/sessions" \
  "${BASE}/volumes/${PROJECT}/framework/views" \
  "${BASE}/volumes/${PROJECT}/bootstrap-cache" \
  "${BASE}/volumes/${PROJECT}/app-uploads" \
  "${BASE}/volumes/${PROJECT}/uploads"
# 定稿：容器内以 root 运行 → rootless 映射为宿主 deploy
# 所以一律 deploy:deploy，不用 www-data(33)，也不用 777
chown -R deploy:deploy \
  "${BASE}/stacks/${PROJECT}" \
  "${BASE}/volumes/${PROJECT}"
chmod 755 \
  "${BASE}/stacks/${PROJECT}" \
  "${BASE}/volumes/${PROJECT}"
chmod 755 "${BASE}/volumes/${PROJECT}/framework"

echo "=== 4. .env ==="
ENVF="${BASE}/stacks/${PROJECT}/.env"
if [ ! -f "${ENVF}" ]; then
  if [ -f "/home/www-data/htdocs/${PROJECT}/.env" ]; then
    cp -a "/home/www-data/htdocs/${PROJECT}/.env" "${ENVF}"
    echo "从旧 htdocs 拷入 .env"
  else
    echo "WARN: 没有 ${ENVF}，请手工放置后 chown deploy:deploy + chmod 600" >&2
  fi
fi
if [ -f "${ENVF}" ]; then
  chown deploy:deploy "${ENVF}"
  chmod 600 "${ENVF}"
  echo "${ENVF} -> deploy:deploy 600"
fi

echo "=== 5. 部署密钥 ==="
install -d -m 700 -o deploy -g deploy /home/deploy/.ssh
if [ -n "${AUTH_FROM}" ] && id "${AUTH_FROM}" >/dev/null 2>&1; then
  SRC="/home/${AUTH_FROM}/.ssh/authorized_keys"
  if [ -f "${SRC}" ]; then
    cat "${SRC}" >> /home/deploy/.ssh/authorized_keys
    sort -u -o /home/deploy/.ssh/authorized_keys /home/deploy/.ssh/authorized_keys
    echo "authorized_keys 已从 ${AUTH_FROM} 同步"
  fi
fi
chown -R deploy:deploy /home/deploy/.ssh
chmod 700 /home/deploy/.ssh
[ -f /home/deploy/.ssh/authorized_keys ] && chmod 600 /home/deploy/.ssh/authorized_keys

echo
echo "=== 结果 ==="
id deploy
ls -ld "${BASE}" "${BASE}/stacks" "${BASE}/stacks/${PROJECT}" "${BASE}/volumes/${PROJECT}"
echo "OK（日志走容器 stdout/stderr，无需 /data/logs/${PROJECT}）"