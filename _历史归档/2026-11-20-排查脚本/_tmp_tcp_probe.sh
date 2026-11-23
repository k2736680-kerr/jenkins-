#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/1005
export DOCKER_HOST=unix:///run/user/1005/docker.sock

echo "=== 1. 用 bash tcp 直连测试（不用 nc）==="
docker exec vega-server bash -lc '
for target in 172.17.0.1:9509 172.17.0.1:9507 10.0.10.14:9509 192.168.5.15:9509; do
  h=${target%:*}; p=${target#*:}
  if timeout 3 bash -c "echo > /dev/tcp/$h/$p" 2>/dev/null; then
    echo "$target REACHABLE"
  else
    echo "$target UNREACHABLE"
  fi
done
' 2>&1

echo
echo "=== 2. 从宿主机看 9509 是谁 ==="
ss -lntp 2>/dev/null | grep 9509
echo "--- 进程 ---"
sudo -n ss -lntp 2>/dev/null | grep 9509 || echo "(需root看进程名)"

echo
echo "=== 3. 容器内 curl 宿主机 9509 ==="
docker exec vega-server bash -lc 'timeout 5 curl -sv http://172.17.0.1:9509/ 2>&1 | head -8' 2>&1
