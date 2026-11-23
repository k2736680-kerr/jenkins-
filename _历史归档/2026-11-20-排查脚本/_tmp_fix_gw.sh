#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/1005
export DOCKER_HOST=unix:///run/user/1005/docker.sock
set -e

echo "=== 1. compose 改 extra_hosts 指向宿主机真实 IP ==="
sed -i 's|"host.docker.internal:host-gateway"|"host.docker.internal:10.0.10.14"|' /data/stacks/vega-server/docker-compose.yaml
grep -A2 'extra_hosts' /data/stacks/vega-server/docker-compose.yaml

echo "=== 2. 重建 ==="
cd /data/stacks/vega-server
docker compose up -d --force-recreate 2>&1 | tail -4
sleep 10

echo "=== 3. 验证解析与连通 ==="
docker exec vega-server bash -lc 'getent hosts host.docker.internal'
docker exec vega-server bash -lc '
for p in 9509 9507; do
  if timeout 3 bash -c "echo > /dev/tcp/host.docker.internal/$p" 2>/dev/null; then
    echo "grpc:$p REACHABLE"
  else
    echo "grpc:$p UNREACHABLE"
  fi
done'

echo "=== 4. 页面 ==="
for i in $(seq 1 15); do
  code=$(curl -s -m 6 -o /dev/null -w '%{http_code}' http://127.0.0.1:19999/admin/auth/login)
  echo "poll=$i http=$code"
  case "$code" in 200) break ;; esac
  sleep 3
done
