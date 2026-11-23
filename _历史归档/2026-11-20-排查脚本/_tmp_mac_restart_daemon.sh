#!/bin/bash
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
D=/opt/homebrew/bin/docker

echo "===== 1. 确认配置已写入 ====="
$D run --rm --privileged --pid=host alpine:3.20 \
  nsenter -t 1 -m -u -i -n -p sh -c 'cat /etc/docker/daemon.json' 2>&1 | tail -15

echo
echo "===== 2. 真正重启 dockerd ====="
$D run --rm --privileged --pid=host alpine:3.20 \
  nsenter -t 1 -m -u -i -n -p sh -c '
    echo "--- dockerd PID ---"
    pidof dockerd
    echo "--- 停止 ---"
    kill -TERM $(pidof dockerd) 2>/dev/null
    sleep 5
    echo "--- 剩余进程 ---"
    pidof dockerd || echo "已退出"
  ' 2>&1 | tail -12

echo
echo "===== 3. 等 Docker 自动拉起 dockerd ====="
for i in $(seq 1 40); do
  if $D info >/dev/null 2>&1; then
    echo "就绪 (等待 $((i*3)) 秒)"
    break
  fi
  sleep 3
done

echo
echo "===== 4. 验证 DNS 与代理 ====="
$D run --rm --privileged --pid=host alpine:3.20 \
  nsenter -t 1 -m -u -i -n -p sh -c 'cat /etc/resolv.conf' 2>&1 | head -5
echo "--- 拉镜像 ---"
$D pull --platform linux/arm64 alpine:3.20 2>&1 | tail -4
