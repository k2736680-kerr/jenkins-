#!/bin/bash
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
D=/opt/homebrew/bin/docker

echo "===== 1. Docker Desktop 虚机网络拓扑 ====="
$D run --rm --privileged --pid=host alpine:3.20 \
  nsenter -t 1 -m -u -i -n -p sh -c '
    echo "--- 虚机 IP ---"
    ip -4 addr show | grep inet | grep -v 127.0.0.1
    echo "--- 路由 ---"
    ip route
    echo "--- DNS 文件 ---"
    ls -la /etc/resolv.conf 2>&1
    cat /etc/resolv.conf 2>&1
  ' 2>&1 | tail -20

echo
echo "===== 2. 虚机能否到 Mac 的 IP ====="
$D run --rm alpine:3.20 sh -c '
  apk add --no-cache curl >/dev/null 2>&1
  echo "--- ping 测试 ---"
  for h in 10.0.33.68 192.168.65.254 192.168.65.1; do
    if ping -c 1 -W 2 $h >/dev/null 2>&1; then echo "$h ping通"; else echo "$h ping不通"; fi
  done
  echo "--- 端口测试 7897 ---"
  for h in 10.0.33.68 192.168.65.254 192.168.65.1; do
    if nc -z -w 3 $h 7897 2>/dev/null; then echo "$h:7897 开放"; else echo "$h:7897 关闭"; fi
  done
  echo "--- 直接测试 Mac IP 的代理 ---"
  curl -s -o /dev/null -m 8 -w "mac_ip_proxy=%{http_code}\n" -x http://10.0.33.68:7897 https://mirrors.aliyun.com 2>&1
' 2>&1 | tail -15

echo
echo "===== 3. macOS 防火墙状态 ====="
echo "5555" | sudo -S -p '' /usr/libexec/ApplicationFirewall/socketfilterfw --getglobalstate 2>&1
echo "--- Clash 是否被拦 ---"
echo "5555" | sudo -S -p '' /usr/libexec/ApplicationFirewall/socketfilterfw --listapps 2>/dev/null | grep -iE 'clash|docker' | head -4
