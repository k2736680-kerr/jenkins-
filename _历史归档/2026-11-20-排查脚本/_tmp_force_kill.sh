#!/bin/bash
echo "=== 1. 找所有相关 PID ==="
PIDS=$(ps -eo pid,cmd | grep -E 'docker build.*arm64|aarch64-binfmt|peclcmd|/usr/bin/yes yes|sh -c -- make' | grep -v grep | awk '{print $1}')
echo "找到 PID: $PIDS"

echo "=== 2. 强杀 ==="
for pid in $PIDS; do
  kill -9 "$pid" 2>/dev/null && echo "killed $pid"
done
sleep 3

echo "=== 3. 再查一次 ==="
REMAIN=$(ps -eo pid,cmd | grep -E 'docker build.*arm64|aarch64-binfmt|peclcmd|/usr/bin/yes yes' | grep -v grep | wc -l)
echo "剩余进程数: $REMAIN"
if [ "$REMAIN" -gt 0 ]; then
  echo "--- 仍存在 ---"
  ps -eo pid,etime,cmd | grep -E 'aarch64-binfmt|peclcmd|yes yes' | grep -v grep | head -5 | cut -c1-120
fi

echo "=== 4. 清理构建缓存容器 ==="
docker ps -a -q | while read cid; do
  status=$(docker inspect -f '{{.State.Status}}' "$cid" 2>/dev/null)
  [ "$status" = "created" ] && docker rm -f "$cid" >/dev/null 2>&1 && echo "removed $cid"
done
echo "done"
