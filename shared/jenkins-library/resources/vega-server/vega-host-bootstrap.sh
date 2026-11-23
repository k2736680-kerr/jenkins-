#!/bin/bash
# 目标机一次性初始化（须 root）。创建 deploy 发布账号与 /data 四类目录。
# 用法：sudo bash vega-host-bootstrap.sh [copy-auth-from-user]
# 默认把 kerr 的 authorized_keys 拷给 deploy，便于 Jenkins 现有密钥先打通。
set -euo pipefail

if [ "$(id -u)" -ne 0 ]; then
  echo "must run as root"
  exit 1
fi

AUTH_FROM="${1:-kerr}"
STACK=vega-server
WWW_UID="${WWW_UID:-33}"
WWW_GID="${WWW_GID:-33}"

if ! id deploy >/dev/null 2>&1; then
  useradd -m -d /home/deploy -s /bin/bash -U deploy
  chmod 750 /home/deploy
  echo "created user deploy"
fi
passwd -l deploy >/dev/null
# 不进 sudoers；只加 docker 组
groupadd -f docker
usermod -aG docker deploy

mkdir -p /data/stacks /data/volumes /data/logs /data/models
chown root:root /data
chmod 755 /data

for d in stacks volumes logs models; do
  chown deploy:deploy "/data/$d"
  chmod 755 "/data/$d"
done

mkdir -p \
  "/data/stacks/${STACK}" \
  "/data/volumes/${STACK}/framework/cache" \
  "/data/volumes/${STACK}/framework/sessions" \
  "/data/volumes/${STACK}/framework/views" \
  "/data/volumes/${STACK}/bootstrap-cache" \
  "/data/logs/${STACK}/app" \
  "/data/logs/${STACK}/nginx"

chown -R deploy:deploy "/data/stacks/${STACK}"
# 容器内 www-data 写 volume/日志：按 uid 授权，不用 777
chown -R "${WWW_UID}:${WWW_GID}" "/data/volumes/${STACK}" "/data/logs/${STACK}"
# stack 仍归 deploy，便于写 compose / current-image
chown -R deploy:deploy "/data/stacks/${STACK}"
chmod 755 "/data/stacks/${STACK}" "/data/volumes/${STACK}" "/data/logs/${STACK}"

# .env：优先从旧 htdocs 拷一份到 stack（配置不进镜像）
SRC_ENV="/home/www-data/htdocs/vega-server/.env"
DST_ENV="/data/stacks/${STACK}/.env"
if [ -f "$SRC_ENV" ] && [ ! -f "$DST_ENV" ]; then
  cp -a "$SRC_ENV" "$DST_ENV"
  echo "copied .env -> $DST_ENV"
fi
if [ -f "$DST_ENV" ]; then
  chown deploy:deploy "$DST_ENV"
  chmod 600 "$DST_ENV"
fi

install -d -m 700 -o deploy -g deploy /home/deploy/.ssh
if id "$AUTH_FROM" >/dev/null 2>&1; then
  SRC_KEYS="/home/${AUTH_FROM}/.ssh/authorized_keys"
  if [ -f "$SRC_KEYS" ]; then
    cat "$SRC_KEYS" >> /home/deploy/.ssh/authorized_keys
    sort -u -o /home/deploy/.ssh/authorized_keys /home/deploy/.ssh/authorized_keys
    echo "authorized_keys synced from ${AUTH_FROM}"
  fi
fi
chown -R deploy:deploy /home/deploy/.ssh
chmod 700 /home/deploy/.ssh
chmod 600 /home/deploy/.ssh/authorized_keys 2>/dev/null || true

echo "bootstrap ok"
echo "  deploy=$(id deploy)"
echo "  stacks=/data/stacks/${STACK}"
echo "  volumes=/data/volumes/${STACK} (uid ${WWW_UID})"
echo "  logs=/data/logs/${STACK} (uid ${WWW_UID})"
ls -la /data /data/stacks /data/stacks/${STACK} | head -40
