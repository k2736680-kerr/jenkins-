#!/bin/bash
echo "=== 1. deploy 权限状态 ==="
id
docker ps --format '{{.Names}}' 2>&1 | head -3
echo
echo "=== 2. 当前容器 ==="
docker ps -a --format '{{.Names}} | {{.Status}}' 2>/dev/null | grep -i vega || echo CANNOT_QUERY
echo
echo "=== 3. 容器内代理变量 ==="
docker exec vega-server bash -lc 'env | grep -iE "^https?_proxy" || echo NO_PROXY_ENV' 2>&1
echo
echo "=== 4. 容器到 9509 ==="
docker exec vega-server bash -lc 'timeout 4 bash -c "echo > /dev/tcp/host.docker.internal/9509" 2>/dev/null && echo REACHABLE || echo UNREACHABLE' 2>&1
echo
echo "=== 5. 页面 ==="
curl -s -m 8 -o /dev/null -w "19999=%{http_code}\n" http://127.0.0.1:19999/admin/auth/login
