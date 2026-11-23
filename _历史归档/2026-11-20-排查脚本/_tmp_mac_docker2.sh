#!/bin/bash
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
D=/opt/homebrew/bin/docker
echo "=== 1. docker 版本 ==="
$D --version 2>&1
$D info --format 'server={{.ServerVersion}} arch={{.Architecture}} os={{.OSType}} root={{.DockerRootDir}}' 2>&1
echo
echo "=== 2. 跑容器（完整报错）==="
$D run --rm alpine:3.19 uname -m 2>&1 | head -20
echo
echo "=== 3. 指定 arm64 ==="
$D run --rm --platform linux/arm64 alpine:3.19 uname -m 2>&1 | head -20
echo
echo "=== 4. 镜像列表 ==="
$D images --format '{{.Repository}}:{{.Tag}} {{.Size}}' 2>&1 | head -8
echo
echo "=== 5. compose ==="
$D compose version 2>&1 | head -2
echo
echo "=== 6. 外网 ==="
curl -s -o /dev/null -m 8 -w "aliyun=%{http_code}\n" https://mirrors.aliyun.com/composer/packages.json
curl -s -o /dev/null -m 8 -w "github=%{http_code}\n" https://github.com
curl -s -o /dev/null -m 6 -w "155jenkins=%{http_code}\n" http://10.0.30.155:39322
