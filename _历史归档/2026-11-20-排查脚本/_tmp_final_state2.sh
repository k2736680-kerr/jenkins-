#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/1005
export DOCKER_HOST=unix:///run/user/1005/docker.sock

echo "=== 1. 容器 ==="
docker ps -a --format '{{.Names}} | {{.Status}}' 2>&1 | grep -i vega || echo NO_VEGA
echo
echo "=== 2. 页面 ==="
curl -s -m 10 -o /tmp/f.html -w "code=%{http_code} size=%{size_download}\n" http://127.0.0.1:19999/admin/auth/login
grep -o '<title>[^<]*</title>' /tmp/f.html 2>/dev/null | head -1
echo
echo "=== 3. nginx 日志已写到 /data ==="
ls -l /data/logs/vega-server/nginx/ 2>&1 | head -5
echo
echo "=== 4. 代理变量应为空 ==="
docker exec vega-server bash -lc 'env | grep -iE "^https?_proxy" || echo NO_PROXY_ENV' 2>&1
echo
echo "=== 5. gRPC 9509 可达性 ==="
docker exec vega-server bash -lc 'getent hosts host.docker.internal; timeout 4 bash -c "echo > /dev/tcp/host.docker.internal/9509" 2>/dev/null && echo GRPC_REACHABLE || echo GRPC_UNREACHABLE' 2>&1
echo
echo "=== 6. 容器日志 ==="
docker logs --tail 10 vega-server 2>&1 | tail -10
