#!/bin/bash
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
D=/opt/homebrew/bin/docker

echo "===== 1. 写入正确的代理地址 10.0.33.68:7897 ====="
$D run --rm --privileged --pid=host alpine:3.20 \
  nsenter -t 1 -m -u -i -n -p sh -c '
    cat > /etc/docker/daemon.json <<"JSON"
{
  "exec-opts": ["native.cgroupdriver=cgroupfs"],
  "features": { "buildkit": true, "containerd-snapshotter": true },
  "dns": ["10.0.33.68"],
  "proxies": {
    "http-proxy": "http://10.0.33.68:7897",
    "https-proxy": "http://10.0.33.68:7897",
    "no-proxy": "localhost,127.0.0.1,10.0.0.0/8,172.16.0.0/12,192.168.0.0/16,*.moyoung.com,*.volces.com"
  }
}
JSON
    echo "已写入"
    cat /etc/docker/daemon.json
  ' 2>&1 | tail -18

echo
echo "===== 2. 重启 dockerd ====="
$D run --rm --privileged --pid=host alpine:3.20 \
  nsenter -t 1 -m -u -i -n -p sh -c 'kill -TERM $(pidof dockerd) 2>/dev/null; echo kill_sent' 2>&1 | tail -2

echo "等待重启..."
for i in $(seq 1 30); do
  if $D info >/dev/null 2>&1; then
    echo "就绪 (等待 $((i*3)) 秒)"
    break
  fi
  sleep 3
done
sleep 5

echo
echo "===== 3. 验证 DNS ====="
$D run --rm alpine:3.20 sh -c 'cat /etc/resolv.conf 2>/dev/null | head -3' 2>&1 | tail -4

echo
echo "===== 4. 拉镜像测试 ====="
$D pull --platform linux/arm64 alpine:3.20 2>&1 | tail -5
