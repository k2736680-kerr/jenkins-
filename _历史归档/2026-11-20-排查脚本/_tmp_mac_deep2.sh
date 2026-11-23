#!/bin/bash
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
D=/opt/homebrew/bin/docker

echo "===== 1. dockerd 是否重启成功并加载新配置 ====="
PID1=$(pgrep -f dockerd | head -1)
echo "dockerd PID: ${PID1:-未运行}"
ls -l /proc/$PID1/environ 2>/dev/null || echo "无法读 environ"
echo "--- 检查 daemon.json 是否被读 ---"
$D info 2>&1 | grep -iE 'proxy' | head -5

echo
echo "===== 2. 容器内直接测代理（用户态）====="
$D run --rm alpine:3.20 sh -c '
  apk add --no-cache curl >/dev/null 2>&1
  echo "--- 代理连通性 ---"
  curl -s -o /dev/null -m 10 -w "aliyun=%{http_code}\n" -x http://10.0.33.68:7897 https://mirrors.aliyun.com 2>&1
  echo "--- dockerhub v2 ---"
  curl -s -o /dev/null -m 15 -w "hub=%{http_code}\n" -x http://10.0.33.68:7897 https://registry-1.docker.io/v2/ 2>&1
  echo "--- 详细错误 ---"
  curl -sv -m 15 -x http://10.0.33.68:7897 https://registry-1.docker.io/v2/ 2>&1 | grep -E "Connected|error|SSL|EOF" | head -5
' 2>&1 | tail -12

echo
echo "===== 3. dockerd 实际使用的代理 ====="
$D run --rm --privileged --pid=host alpine:3.20 \
  nsenter -t 1 -m -u -i -n -p sh -c '
    echo "--- 进程环境 ---"
    tr "\0" "\n" < /proc/$(pidof dockerd)/environ 2>/dev/null | grep -i proxy
    echo "--- 用 curl 从虚机测试 ---"
    curl -s -o /dev/null -m 10 -w "vm_to_hub=%{http_code}\n" -x http://10.0.33.68:7897 https://registry-1.docker.io/v2/ 2>&1
  ' 2>&1 | tail -8
