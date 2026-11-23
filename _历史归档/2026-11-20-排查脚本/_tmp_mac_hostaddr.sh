#!/bin/bash
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
D=/opt/homebrew/bin/docker

echo "===== 1. Docker 虚拟机里看到的宿主机地址 ====="
$D run --rm --privileged --pid=host alpine:3.20 \
  nsenter -t 1 -m -u -i -n -p sh -c '
    echo "--- 默认路由 ---"
    ip route | head -3
    echo "--- 网关 ---"
    ip route | grep default | awk "{print \$3}"
    echo "--- DNS ---"
    cat /etc/resolv.conf 2>/dev/null || echo "无 resolv.conf"
  ' 2>&1 | tail -10

echo
echo "===== 2. 从容器测试到 Mac 的 7897 ====="
$D run --rm alpine:3.20 sh -c '
  for h in 10.0.2.2 192.168.65.254 192.168.65.1 host.docker.internal; do
    if timeout 3 nc -z $h 7897 2>/dev/null; then echo "$h:7897 可达"; else echo "$h:7897 不可达"; fi
  done
' 2>&1 | tail -6

echo
echo "===== 3. Mac 上 Clash 监听地址 ====="
netstat -an 2>/dev/null | grep LISTEN | grep 7897
echo "--- 是否只监听 127.0.0.1（关键）---"
lsof -nP -iTCP:7897 -sTCP:LISTEN 2>/dev/null | head -3
