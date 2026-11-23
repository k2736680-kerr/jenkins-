#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/1005
export DOCKER_HOST=unix:///run/user/1005/docker.sock

echo "=== 1. 容器 ==="
docker ps -a --format '{{.Names}} | {{.Status}}' 2>&1 | grep -i vega || echo NO_VEGA
echo
echo "=== 2. 页面 ==="
curl -s -m 10 -o /tmp/pp.html -w "code=%{http_code} size=%{size_download}\n" http://127.0.0.1:19999/admin/auth/login
grep -o '<title>[^<]*</title>' /tmp/pp.html 2>/dev/null | head -1
echo
echo "=== 3. 代理变量（应为空）==="
docker exec vega-server bash -lc 'env | grep -iE "^https?_proxy" || echo NO_PROXY_ENV' 2>&1
echo
echo "=== 4. gRPC 目标可达 ==="
docker exec vega-server bash -lc 'getent hosts host.docker.internal; timeout 4 bash -c "echo > /dev/tcp/host.docker.internal/9509" 2>/dev/null && echo GRPC_REACHABLE || echo GRPC_UNREACHABLE' 2>&1
echo
echo "=== 5. 容器日志 ==="
docker logs --tail 12 vega-server 2>&1 | tail -12
