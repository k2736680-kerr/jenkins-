#!/bin/bash
echo "=== 1. 杀掉卡死的构建 ==="
pkill -f 'docker build.*arm64' && echo "构建进程已杀" || echo "无构建进程"
sleep 2

echo "=== 2. 清理 qemu 残留 ==="
pkill -f 'aarch64-binfmt-P' 2>/dev/null && echo "qemu 进程已清理" || echo "无 qemu 残留"
sleep 1

echo "=== 3. 清理卡住的容器 ==="
docker rm -f 1e50607e40e0 2>/dev/null && echo "容器已删" || echo "容器不存在"
# 清理 builder 缓存里的僵死容器
docker ps -a --filter status=created --format '{{.ID}}' | head -5 | xargs -r docker rm -f 2>/dev/null

echo "=== 4. 确认无残留 ==="
ps -eo etime,cmd | grep -E 'docker build|aarch64-binfmt|pecl' | grep -v grep | head -5 || echo "已清理干净"

echo "=== 5. 磁盘释放情况 ==="
docker system df 2>/dev/null | head -4
