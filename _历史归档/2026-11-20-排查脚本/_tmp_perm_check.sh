#!/bin/bash
echo "=== /data 目录权限 ==="
ls -ld /data /data/volumes /data/logs /data/stacks 2>&1
echo "=== vega 相关 ==="
ls -ld /data/volumes/vega-server /data/logs/vega-server /data/stacks/vega-server 2>&1
ls -ld /data/volumes/vega-server/* 2>/dev/null | head -6
echo "=== deploy 能写哪里 ==="
for d in /data/volumes/vega-server /data/logs/vega-server /data/stacks/vega-server; do
  [ -w "$d" ] && echo "$d WRITABLE" || echo "$d NOT_WRITABLE"
done
echo "=== 家目录可用空间 ==="
df -h /home/deploy | tail -1
