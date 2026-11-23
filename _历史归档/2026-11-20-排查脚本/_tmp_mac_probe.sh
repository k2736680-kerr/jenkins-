#!/bin/bash
echo "=== arch ==="
uname -m
echo "=== docker ==="
docker --version 2>&1
docker info --format 'server={{.ServerVersion}} arch={{.Architecture}}' 2>&1 | head -2
echo "=== run arm64 container ==="
docker run --rm --platform linux/arm64 alpine:3.19 uname -m 2>&1 | tail -2
echo "=== compose ==="
docker compose version 2>&1 | head -1
echo "=== disk ==="
df -h / 2>/dev/null | tail -1
echo "=== network to 155 proxy ==="
curl -s -o /dev/null -m 6 -w "proxy155=%{http_code}\n" http://10.0.30.155:17887 2>&1
echo "=== network to aliyun ==="
curl -s -o /dev/null -m 8 -w "aliyun=%{http_code}\n" https://mirrors.aliyun.com/composer/packages.json 2>&1
echo "=== whoami ==="
whoami
