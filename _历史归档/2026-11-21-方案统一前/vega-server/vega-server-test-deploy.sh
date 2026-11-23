#!/bin/bash
# 在 10.0.80.214 上更新 vega-server 测试环境（Docker）。
# 由 Jenkins SSH 调用；需要 kerr 可 sudo，代码目录属主 www-data。
#
# 环境变量：
#   GIT_FULL  必填，要发布的完整 commit
#   GIT_SHA   可选，短 sha（仅日志）
#   BRANCH    可选，默认 main
set -euo pipefail

REPO=/home/www-data/htdocs/vega-server
BRANCH="${BRANCH:-main}"
GIT_FULL="${GIT_FULL:?GIT_FULL is required}"
GIT_SHA="${GIT_SHA:-$GIT_FULL}"
CONTAINER="${VEGA_CONTAINER:-develoment}"

echo "deploy vega-server ${GIT_SHA} (${GIT_FULL}) branch=${BRANCH} container=${CONTAINER}"

sudo -n true || {
  echo "ERROR: kerr 需要免密 sudo（或 Jenkins 用的账号要能无交互 sudo）" >&2
  exit 1
}

# 1) 同步代码到 htdocs（www-data 工作区；develoment 把整个 htdocs 挂到 /data）
sudo -n -u www-data bash -lc "
  set -euo pipefail
  cd '$REPO'
  git remote get-url origin >/dev/null
  git fetch --prune origin
  git rev-parse --verify '${GIT_FULL}^{commit}' >/dev/null
  git checkout -B '$BRANCH' '$GIT_FULL'
  git reset --hard '$GIT_FULL'
  git rev-parse --short HEAD
  git log -1 --oneline
"

# 2) 在 PHP 8.2 容器里装依赖（与线上 develoment 一致），写回挂载目录
sudo -n docker exec -u www-data -w /data/vega-server "$CONTAINER" bash -lc '
  set -euo pipefail
  composer install --no-interaction --prefer-dist --no-progress --no-dev \
    --ignore-platform-req=ext-imagick --ignore-platform-req=ext-grpc || \
  composer install --no-interaction --prefer-dist --no-progress \
    --ignore-platform-req=ext-imagick --ignore-platform-req=ext-grpc
  php artisan optimize:clear || true
  php artisan config:cache || true
  php artisan route:cache || true
  php artisan view:cache || true
'

# 3) 重载 PHP-FPM（不重启整容器，避免影响同机其它站点）
if sudo -n docker exec "$CONTAINER" bash -lc 'kill -USR2 $(cat /run/php/php8.2-fpm.pid)'; then
  echo "php8.2-fpm reloaded"
else
  echo "WARN: php-fpm reload failed, fallback restart container"
  sudo -n docker restart "$CONTAINER"
fi

# 4) 健康检查：本机 :81 + Host 头
code="$(curl -s -o /dev/null -w '%{http_code}' -H 'Host: vega.test.moyoung.com' http://127.0.0.1:81/admin/auth/login || true)"
echo "health_http=${code}"
case "$code" in
  200|302|301) echo "DEPLOY_OK vega-server ${GIT_SHA}" ;;
  *)
    echo "ERROR: unexpected health status ${code}" >&2
    exit 1
    ;;
esac
