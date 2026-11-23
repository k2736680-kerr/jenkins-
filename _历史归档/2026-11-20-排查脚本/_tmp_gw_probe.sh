#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/1005
export DOCKER_HOST=unix:///run/user/1005/docker.sock

echo "=== 1. rootless 容器内的默认网关（宿主机地址）==="
docker run --rm alpine:3.19 sh -c 'ip route 2>/dev/null | head -3; echo "---"; cat /proc/net/route 2>/dev/null | head -3' 2>&1

echo "=== 2. 实测 10.0.2.2 能否到 9509 ==="
docker run --rm alpine:3.19 sh -c 'timeout 4 nc -z 10.0.2.2 9509 2>/dev/null && echo GW_9509_OK || echo GW_9509_FAIL' 2>&1

echo "=== 3. 宿主机的 docker0 地址 ==="
ip -4 addr show docker0 2>/dev/null | grep inet || echo NO_DOCKER0
echo "=== 4. 宿主机所有 IPv4 ==="
ip -4 addr show 2>/dev/null | grep -E 'inet ' | awk '{print $2}' | head -8

echo "=== 5. 9509 绑定地址 ==="
ss -lntp 2>/dev/null | grep 9509
