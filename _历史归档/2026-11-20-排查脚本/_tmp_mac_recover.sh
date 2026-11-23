#!/bin/bash
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
D=/opt/homebrew/bin/docker

echo "===== 1. 当前 Docker 状态 ====="
pgrep -fl 'Docker Desktop|com.docker.backend' | head -5 || echo "无 Docker 进程"
$D info --format 'server={{.ServerVersion}}' 2>&1 | head -2

echo
echo "===== 2. 尝试用 open -a 启动 ====="
open -a /Applications/Docker.app 2>&1 && echo "open 已执行" || echo "open 失败"

echo "--- 等待就绪 ---"
for i in $(seq 1 60); do
  if $D info >/dev/null 2>&1; then
    echo "Docker 就绪 (等待 $((i*3)) 秒)"
    break
  fi
  sleep 3
done

echo
echo "===== 3. 最终状态 ====="
pgrep -fl 'Docker Desktop' | head -3 || echo "Docker Desktop 未运行"
$D info --format 'server={{.ServerVersion}} root={{.DockerRootDir}}' 2>&1 | head -2
