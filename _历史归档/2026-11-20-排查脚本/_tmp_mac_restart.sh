#!/bin/bash
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"

echo "===== 1. 重启 Docker Desktop ====="
osascript -e 'quit app "Docker"' 2>/dev/null || pkill -f 'Docker Desktop' 2>/dev/null
echo "已请求退出，等待..."
sleep 8

open -a Docker 2>/dev/null && echo "已启动 Docker Desktop" || echo "启动失败"
echo "等待 daemon 就绪..."
for i in $(seq 1 40); do
  if /opt/homebrew/bin/docker info >/dev/null 2>&1; then
    echo "Docker 就绪 (第 ${i} 次探测)"
    break
  fi
  sleep 3
done

echo
echo "===== 2. 验证代理生效 ====="
/opt/homebrew/bin/docker info --format '{{json .}}' 2>/dev/null | python3 -c "
import json,sys
try:
    d=json.load(sys.stdin)
    for k in ['HttpProxy','HttpsProxy','NoProxy']:
        print(f'{k} = {d.get(k) or \"(空)\"}')
except Exception as e:
    print('解析失败', e)
"

echo
echo "===== 3. 拉镜像测试 ====="
/opt/homebrew/bin/docker pull --platform linux/arm64 php:8.2-fpm 2>&1 | tail -6
