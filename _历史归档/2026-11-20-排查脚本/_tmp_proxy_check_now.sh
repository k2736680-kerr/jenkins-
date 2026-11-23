#!/bin/bash
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"

echo "===== 1. Clash 进程还在吗 ====="
pgrep -fl 'verge-mihomo' | head -2 || echo "Clash 内核未运行"

echo
echo "===== 2. 7897 还在监听吗 ====="
netstat -an 2>/dev/null | grep LISTEN | grep 7897 | head -3 || echo "7897 无监听"

echo
echo "===== 3. Mac 本机走代理通吗 ====="
curl -s -o /dev/null -m 8 -w "mac_127=%{http_code}\n" -x http://127.0.0.1:7897 https://mirrors.aliyun.com 2>&1
curl -s -o /dev/null -m 8 -w "mac_lan=%{http_code}\n" -x http://10.0.33.68:7897 https://mirrors.aliyun.com 2>&1

echo
echo "===== 4. Mac 直连外网通吗 ====="
curl -s -o /dev/null -m 8 -w "direct=%{http_code}\n" https://mirrors.aliyun.com 2>&1
ping -c 2 -t 2 223.5.5.5 2>&1 | tail -2

echo
echo "===== 5. 从容器里测（关键）====="
/opt/homebrew/bin/docker run --rm alpine:3.20 sh -c '
  apk add --no-cache curl >/dev/null 2>&1
  curl -s -o /dev/null -m 8 -w "container_via_proxy=%{http_code}\n" -x http://10.0.33.68:7897 https://mirrors.aliyun.com 2>&1
' 2>&1 | tail -3
