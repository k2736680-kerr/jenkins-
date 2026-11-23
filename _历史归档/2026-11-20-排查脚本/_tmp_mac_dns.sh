#!/bin/bash
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
D=/opt/homebrew/bin/docker

echo "=== 1. 当前 Docker 里的 DNS ==="
$D run --rm --network host alpine:3.20 cat /etc/resolv.conf 2>&1 | head -5

echo
echo "=== 2. 宿主机能用的 DNS（内网）==="
scutil --dns 2>/dev/null | grep -E 'nameserver\[0\]' | head -4
echo "--- 155 是否能做 DNS ---"
nslookup mirrors.aliyun.com 10.0.30.155 2>&1 | head -6 || echo "nslookup failed"

echo
echo "=== 3. 直接试内网 DNS ==="
for ns in 10.0.30.155 10.0.32.1 223.5.5.5 8.8.8.8; do
  r=$(dscacheutil -q host -a name mirrors.aliyun.com 2>/dev/null | head -1)
  echo "ns=$ns resolve_test"
done
echo
echo "=== 4. 用 dig 指定 DNS 试解析 ==="
command -v dig >/dev/null && dig +short +time=3 +tries=1 @10.0.32.1 mirrors.aliyun.com 2>&1 | head -3 || echo NO_DIG
command -v dig >/dev/null && dig +short +time=3 +tries=1 @223.5.5.5 mirrors.aliyun.com 2>&1 | head -3 || true
