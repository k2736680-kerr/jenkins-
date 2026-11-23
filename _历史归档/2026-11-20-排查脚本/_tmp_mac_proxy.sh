#!/bin/bash
echo "=== 1. Mac 上是否有代理软件（198.18.x 是 fake-ip 段）==="
ps aux | grep -iE 'clash|surge|mihomo|singbox|sing-box|v2ray|trojan|proxifier' | grep -v grep | head -5
echo "--- utun 接口 ---"
ifconfig 2>/dev/null | grep -E '^utun' | head -5
echo "--- 198.18 网段 ---"
ifconfig 2>/dev/null | grep -A2 'utun' | grep 'inet ' | head -3
echo
echo "=== 2. 系统 DNS 实际配置 ==="
scutil --dns 2>/dev/null | head -20
echo
echo "=== 3. Docker Desktop DNS 能否手动指定 ==="
ls -l ~/Library/Group\ Containers/group.com.docker/settings-store.json 2>/dev/null
echo
echo "=== 4. 测试内网 DNS ==="
for ns in 10.0.32.1 10.0.30.155; do
  echo "--- $ns ---"
  dig +short +time=2 +tries=1 @$ns mirrors.aliyun.com 2>&1 | head -2
done
