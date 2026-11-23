#!/bin/bash
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
D=/opt/homebrew/bin/docker

echo "===== 1. 从 Mac 直接测 dockerhub 和国内源 ====="
for u in "https://registry-1.docker.io/v2/" "https://docker.m.daocloud.io/v2/" "https://mirrors.aliyun.com"; do
  code=$(curl -s -o /dev/null -m 12 -w "%{http_code}" -x http://127.0.0.1:7897 "$u" 2>/dev/null)
  echo "via_proxy $u -> ${code:-fail}"
done

echo
echo "===== 2. 按失败原因分类 ====="
echo "--- 直连 dockerhub（不走代理）---"
curl -s -o /dev/null -m 10 -w "direct_hub=%{http_code}\n" https://registry-1.docker.io/v2/ 2>&1
echo "--- 走代理 dockerhub ---"
curl -s -o /dev/null -m 12 -w "proxy_hub=%{http_code}\n" -x http://127.0.0.1:7897 https://registry-1.docker.io/v2/ 2>&1

echo
echo "===== 3. 试拉国内镜像源 ====="
$D pull --platform linux/arm64 docker.m.daocloud.io/library/alpine:3.20 2>&1 | tail -4

echo
echo "===== 4. 试拉 155 内网的镜像 ====="
$D pull moyoung-ap-southeast-1.cr.volces.com/service/php-runtime:8.2-fpm-arm64 2>&1 | tail -3
