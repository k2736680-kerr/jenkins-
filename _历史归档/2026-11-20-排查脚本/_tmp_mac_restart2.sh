#!/bin/bash
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
D=/opt/homebrew/bin/docker

echo "===== 1. 找 daemon.json 位置 ====="
for p in "$HOME/.docker/daemon.json" "/etc/docker/daemon.json"; do
  [ -f "$p" ] && echo "存在: $p"
done
echo "--- Docker Desktop 虚拟机内的配置 ---"
$D run --rm --privileged --pid=host alpine:3.20 nsenter -t 1 -m -u -i -n -p sh -c 'cat /etc/docker/daemon.json 2>/dev/null' 2>&1 | head -20

echo
echo "===== 2. 彻底重启 Docker Desktop ====="
pkill -f 'Docker Desktop' 2>/dev/null
pkill -f 'com.docker.backend' 2>/dev/null
sleep 10

echo "--- 确认已停 ---"
pgrep -f 'Docker Desktop' >/dev/null && echo "仍在运行" || echo "已停止"

echo "--- 启动 ---"
open -a Docker
for i in $(seq 1 60); do
  if $D info >/dev/null 2>&1; then
    echo "Docker 就绪 (等待 $((i*3)) 秒)"
    break
  fi
  sleep 3
done

echo
echo "===== 3. 代理是否生效 ====="
$D info 2>/dev/null | grep -iE 'proxy|registry' | head -6
echo "--- 拉镜像测试 ---"
$D pull --platform linux/arm64 alpine:3.20 2>&1 | tail -4
