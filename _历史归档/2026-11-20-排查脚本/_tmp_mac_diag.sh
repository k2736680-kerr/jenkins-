#!/bin/bash
echo "=== 1. docker 形态 ==="
docker context ls 2>&1 | head -5
echo "--- DOCKER_HOST ---"
echo "${DOCKER_HOST:-unset}"
echo "--- docker info 关键项 ---"
docker info --format 'name={{.Name}} server={{.ServerVersion}} arch={{.Architecture}} os={{.OSType}} root={{.DockerRootDir}}' 2>&1
echo
echo "=== 2. 跑容器报错（完整）==="
docker run --rm alpine:3.19 uname -m 2>&1 | head -15
echo
echo "=== 3. 指定 platform ==="
docker run --rm --platform linux/arm64 alpine:3.19 uname -m 2>&1 | head -15
echo
echo "=== 4. 本地镜像 ==="
docker images --format '{{.Repository}}:{{.Tag}} {{.Size}}' 2>&1 | head -8
echo
echo "=== 5. compose 插件 ==="
docker compose version 2>&1 | head -2
echo
echo "=== 6. 网络出口 ==="
curl -s -o /dev/null -m 6 -w "aliyun=%{http_code}\n" https://mirrors.aliyun.com/composer/packages.json 2>&1
curl -s -o /dev/null -m 6 -w "github=%{http_code}\n" https://github.com 2>&1
curl -s -o /dev/null -m 6 -w "155=%{http_code}\n" http://10.0.30.155:39322 2>&1
echo "--- proxy env ---"
env | grep -i proxy || echo NO_PROXY
