#!/bin/bash
echo "=== 1. 155 上的镜像（昨晚构建的）==="
docker images --format '{{.Repository}}:{{.Tag}} | {{.Size}} | {{.CreatedSince}}' | grep -iE 'vega|php-runtime|8\.2' | head -15

echo
echo "=== 2. 155 上的构建目录 ==="
ls -la /home/kerr/vega-build/docker/8.2-fpm/ 2>/dev/null || echo "无 8.2-fpm 目录"
echo "--- php-runtime 目录 ---"
ls -la /home/kerr/php-runtime/ 2>/dev/null || echo "无 php-runtime 目录"
find /home/kerr -maxdepth 2 -name 'Dockerfile' -newermt '2026-11-18' 2>/dev/null | head -10

echo
echo "=== 3. 最近构建的文件 ==="
find /home/kerr -maxdepth 3 -name '*php-runtime*' 2>/dev/null | head -10
ls -lt /home/kerr/*.tar.gz 2>/dev/null | head -5

echo
echo "=== 4. 是否有构建中的进程 ==="
ps -eo etime,cmd | grep -E 'docker (build|save)' | grep -v grep | head -3 || echo "无构建进程"
