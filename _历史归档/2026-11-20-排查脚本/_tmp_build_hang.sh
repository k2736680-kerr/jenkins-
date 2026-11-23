#!/bin/bash
echo "=== 1. 构建进程详情 ==="
ps -eo pid,etime,pcpu,stat,cmd | grep 'docker build' | grep -v grep | head -3

echo
echo "=== 2. 构建内部在干什么（qemu 进程）==="
ps -eo etime,pcpu,cmd 2>/dev/null | grep -E 'aarch64-binfmt|composer|pecl|make|gcc|apt-get|phpize' | grep -v grep | head -8

echo
echo "=== 3. 构建容器状态 ==="
docker ps -a --format '{{.ID}} {{.Image}} {{.Status}}' | head -8

echo
echo "=== 4. 是否有卡住的 buildkit ==="
docker system df 2>/dev/null | head -4

echo
echo "=== 5. 那个 8.2-fpm Dockerfile 是什么内容 ==="
head -20 /home/kerr/vega-build/docker/8.2-fpm/Dockerfile 2>/dev/null
