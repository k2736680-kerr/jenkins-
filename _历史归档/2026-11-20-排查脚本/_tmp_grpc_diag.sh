#!/bin/bash
echo "=== 1. 容器里的代理变量（关键）==="
docker exec vega-server bash -lc 'env | grep -iE "proxy" | sort' 2>&1
echo
echo "=== 2. .env 里的 grpc / flow 配置 ==="
grep -iE "grpc|flow|9509|SCREEN" /data/stacks/vega-server/.env 2>/dev/null
echo
echo "=== 3. 宿主机 9509 有服务吗 ==="
ss -lnt 2>/dev/null | grep 9509 || echo PORT_9509_NOT_LISTENING
echo
echo "=== 4. 容器能到宿主机 9509 吗 ==="
docker exec vega-server bash -lc 'timeout 3 bash -c "echo > /dev/tcp/host.docker.internal/9509" 2>/dev/null && echo REACHABLE || echo UNREACHABLE' 2>&1
echo
echo "=== 5. 容器 hosts ==="
docker exec vega-server bash -lc 'grep docker /etc/hosts' 2>&1
