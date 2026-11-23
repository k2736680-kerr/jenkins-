#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/1005
export DOCKER_HOST=unix:///run/user/1005/docker.sock

echo "=== 1. 容器 ==="
docker ps --format '{{.Names}} | {{.Status}}' 2>&1 | grep -i vega
echo
echo "=== 2. 代理变量（关键，应为空）==="
docker exec vega-server bash -lc 'env | grep -iE "^https?_proxy" || echo NO_PROXY_ENV' 2>&1
echo
echo "=== 3. host.docker.internal 解析到哪 ==="
docker exec vega-server bash -lc 'getent hosts host.docker.internal' 2>&1
echo
echo "=== 4. 9509 是否可达（gRPC 关键）==="
docker exec vega-server bash -lc 'timeout 4 bash -c "echo > /dev/tcp/host.docker.internal/9509" 2>/dev/null && echo GRPC_REACHABLE || echo GRPC_UNREACHABLE' 2>&1
echo
echo "=== 5. 页面 ==="
curl -s -m 8 -o /dev/null -w "19999=%{http_code}\n" http://127.0.0.1:19999/admin/auth/login
