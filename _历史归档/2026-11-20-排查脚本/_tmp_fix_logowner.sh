#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/1005
export DOCKER_HOST=unix:///run/user/1005/docker.sock

echo "=== 1. 当前归属（问题所在）==="
ls -ld /data/logs/vega-server /data/logs/vega-server/nginx /data/logs/vega-server/app 2>&1
ls -l /data/logs/vega-server/nginx/ 2>&1 | head -3
echo "deploy 能写 nginx 目录? $([ -w /data/logs/vega-server/nginx ] && echo YES || echo NO)"

echo "=== 2. deploy 是父目录属主，可删可重建 ==="
rm -rf /data/logs/vega-server/nginx 2>&1 || echo RM_FAIL
mkdir -p /data/logs/vega-server/nginx
chmod 775 /data/logs/vega-server/nginx
ls -ld /data/logs/vega-server/nginx
echo "现在可写? $([ -w /data/logs/vega-server/nginx ] && echo YES || echo NO)"

echo "=== 3. 容器重启 ==="
docker restart vega-server 2>&1 | tail -2
sleep 12

echo "=== 4. 状态 ==="
docker ps -a --format '{{.Names}} | {{.Status}}' | grep -i vega
echo "--- nginx 日志 ---"
ls -l /data/logs/vega-server/nginx/ 2>&1 | head -4
echo "--- 页面 ---"
for i in $(seq 1 15); do
  code=$(curl -s -m 6 -o /dev/null -w '%{http_code}' http://127.0.0.1:19999/admin/auth/login)
  echo "poll=$i http=$code"
  case "$code" in 200) break ;; esac
  sleep 3
done
echo "--- 容器日志 ---"
docker logs --tail 8 vega-server 2>&1 | tail -8
