#!/bin/bash
echo "=== 1. 基础网络 ==="
echo "--- 默认路由 ---"
netstat -rn 2>/dev/null | grep -E '^default' | head -3
route -n get default 2>/dev/null | head -5
echo "--- 本机 IP ---"
ifconfig 2>/dev/null | grep 'inet ' | grep -v 127.0.0.1 | head -5
echo
echo "=== 2. DNS 配置 ==="
cat /etc/resolv.conf 2>/dev/null
echo "--- scutil DNS ---"
scutil --dns 2>/dev/null | grep -E 'nameserver|domain' | head -10
echo
echo "=== 3. 连通性测试 ==="
echo "--- 到 155 ---"
ping -c 2 -W 2000 10.0.30.155 2>&1 | tail -3
echo "--- 到公网 IP ---"
ping -c 2 -W 2000 223.5.5.5 2>&1 | tail -3
echo
echo "=== 4. DNS 解析测试 ==="
for h in mirrors.aliyun.com registry-1.docker.io github.com; do
  r=$(dscacheutil -q host -a name $h 2>/dev/null | grep ip_address | head -1)
  echo "$h -> ${r:-FAIL}"
done
echo
echo "=== 5. HTTP 直连测试 ==="
curl -s -o /dev/null -m 8 -w "aliyun_http=%{http_code}\n" https://mirrors.aliyun.com/composer/packages.json
curl -s -o /dev/null -m 8 -w "baidu=%{http_code}\n" https://www.baidu.com
echo
echo "=== 6. Docker 守护进程 DNS 配置 ==="
cat ~/.docker/daemon.json 2>/dev/null || echo "no user daemon.json"
ls -l /Applications/Docker.app/Contents/Resources/ 2>/dev/null | head -3
echo "--- Docker Desktop 设置 ---"
cat ~/Library/Group\ Containers/group.com.docker/settings-store.json 2>/dev/null | head -40 || echo "no settings"
