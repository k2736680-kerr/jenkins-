#!/bin/bash
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"

echo "===== 1. 重启 Clash Verge 内核 ====="
# 通过 Verge 的 API 无法直接重启，用 launchd 重启服务
launchctl kickstart -k system/io.github.clash-verge-rev.service 2>/dev/null && echo "kickstart 已执行" || echo "kickstart 失败"

sleep 5
echo "--- 进程状态 ---"
pgrep -fl 'verge-mihomo' | head -2 || echo "mihomo 未运行"

echo
echo "===== 2. 监听地址是否变成 0.0.0.0 ====="
netstat -an 2>/dev/null | grep LISTEN | grep 7897 | head -3

echo
echo "===== 3. 从局域网地址测试 ====="
IP=$(ifconfig en0 2>/dev/null | grep 'inet ' | awk '{print $2}' | head -1)
echo "Mac 内网 IP: ${IP:-未取到}"
if [ -n "$IP" ]; then
  curl -s -o /dev/null -m 8 -w "via_lan_ip=%{http_code}\n" -x http://$IP:7897 https://mirrors.aliyun.com 2>&1
fi

echo
echo "===== 4. Docker 里测试 ====="
/opt/homebrew/bin/docker run --rm alpine:3.20 sh -c '
  apk add --no-cache curl >/dev/null 2>&1
  for h in 192.168.65.254 host.docker.internal; do
    code=$(curl -s -o /dev/null -m 10 -w "%{http_code}" -x http://$h:7897 https://mirrors.aliyun.com 2>/dev/null)
    echo "$h:7897 -> ${code:-fail}"
  done
' 2>&1 | tail -4
