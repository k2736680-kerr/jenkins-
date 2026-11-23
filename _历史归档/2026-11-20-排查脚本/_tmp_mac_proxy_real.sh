#!/bin/bash
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
D=/opt/homebrew/bin/docker

echo "===== 1. 从容器里实际测试代理能否上网 ====="
$D run --rm alpine:3.20 sh -c '
  echo "--- 用 192.168.65.254:7897 ---"
  wget -q -T 8 -O /dev/null --proxy=off http://192.168.65.254:7897 2>&1 | head -2
  echo "--- curl 测试 ---"
  apk add --no-cache curl >/dev/null 2>&1
  curl -s -o /dev/null -m 10 -w "via_254=%{http_code}\n" -x http://192.168.65.254:7897 https://mirrors.aliyun.com 2>&1
  curl -s -o /dev/null -m 10 -w "via_host=%{http_code}\n" -x http://host.docker.internal:7897 https://mirrors.aliyun.com 2>&1
' 2>&1 | tail -8

echo
echo "===== 2. 从 Mac 宿主测试 7897 是否真代理 ====="
curl -s -o /dev/null -m 10 -w "mac_via_7897=%{http_code}\n" -x http://127.0.0.1:7897 https://mirrors.aliyun.com 2>&1
curl -s -o /dev/null -m 10 -w "mac_via_7897_docker=%{http_code}\n" -x http://127.0.0.1:7897 https://registry-1.docker.io/v2/ 2>&1

echo
echo "===== 3. Clash 是否允许局域网 ====="
grep -iE 'allow-lan|bind-address|mixed-port|port' "$HOME/Library/Application Support/io.github.clash-verge-rev.clash-verge-rev/clash-verge.yaml" 2>/dev/null | head -8
