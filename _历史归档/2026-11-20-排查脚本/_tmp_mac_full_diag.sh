#!/bin/bash
echo "===== 1. 网络基础 ====="
echo "--- 路由 ---"
route -n get default 2>/dev/null | grep -E 'gateway|interface'
echo "--- IP ---"
ifconfig 2>/dev/null | grep 'inet ' | grep -v 127.0.0.1
echo "--- utun (TUN模式) ---"
ifconfig 2>/dev/null | grep -E '^utun' | head -3

echo
echo "===== 2. 代理进程 ====="
ps aux | grep -iE 'clash|mihomo|verge' | grep -v grep | head -3
echo "--- 代理端口监听 ---"
netstat -an 2>/dev/null | grep LISTEN | grep -E '7890|7891|7897|9090|17887' | head -8
lsof -nP -iTCP -sTCP:LISTEN 2>/dev/null | grep -iE 'clash|mihomo|verge' | head -5

echo
echo "===== 3. DNS 实际状态 ====="
scutil --dns 2>/dev/null | grep -E 'nameserver' | head -6
echo "--- /etc/resolv.conf ---"
cat /etc/resolv.conf 2>/dev/null | grep -v '^#' | head -5

echo
echo "===== 4. 连通性 ====="
echo "--- ping 网关 ---"
ping -c 2 -t 2 10.0.32.1 2>&1 | tail -2
echo "--- ping 155 ---"
ping -c 2 -t 2 10.0.30.155 2>&1 | tail -2
echo "--- HTTP 直连 ---"
curl -s -o /dev/null -m 6 -w "aliyun=%{http_code}\n" https://mirrors.aliyun.com 2>&1
echo "--- 走常见代理端口 ---"
for p in 7890 7897 1080; do
  curl -s -o /dev/null -m 5 -w "proxy$p=%{http_code}\n" -x http://127.0.0.1:$p https://mirrors.aliyun.com 2>&1
done
