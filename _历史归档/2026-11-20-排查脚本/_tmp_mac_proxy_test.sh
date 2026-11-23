#!/bin/bash
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
D=/opt/homebrew/bin/docker

echo "===== 1. 代理能力验证 ====="
curl -s -o /dev/null -m 10 -w "aliyun_via_7897=%{http_code}\n" -x http://127.0.0.1:7897 https://mirrors.aliyun.com
curl -s -o /dev/null -m 10 -w "dockerhub_via_7897=%{http_code}\n" -x http://127.0.0.1:7897 https://registry-1.docker.io/v2/
curl -s -o /dev/null -m 10 -w "github_via_7897=%{http_code}\n" -x http://127.0.0.1:7897 https://github.com

echo
echo "===== 2. Docker Desktop 当前代理配置 ====="
cat ~/Library/Group\ Containers/group.com.docker/settings-store.json 2>/dev/null | grep -iE 'proxy|Proxy' | head -8

echo
echo "===== 3. Docker daemon 实际用的代理 ====="
$D info --format '{{json .}}' 2>/dev/null | python3 -c "
import json,sys
d=json.load(sys.stdin)
for k in ['HttpProxy','HttpsProxy','NoProxy']:
    print(k, '=', d.get(k,'(空)'))
" 2>/dev/null || echo "无法读取"

echo
echo "===== 4. 测试拉镜像 ====="
$D pull --platform linux/arm64 php:8.2-fpm 2>&1 | tail -6
