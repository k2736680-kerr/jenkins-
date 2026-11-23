#!/bin/bash
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
D=/opt/homebrew/bin/docker

echo "===== 1. 配置国内 registry-mirrors ====="
$D run --rm --privileged --pid=host alpine:3.20 \
  nsenter -t 1 -m -u -i -n -p sh -c '
    cat > /etc/docker/daemon.json <<"JSON"
{
  "exec-opts": ["native.cgroupdriver=cgroupfs"],
  "features": { "buildkit": true, "containerd-snapshotter": true },
  "dns": ["10.0.33.68", "223.5.5.5"],
  "registry-mirrors": [
    "https://docker.m.daocloud.io",
    "https://docker.1ms.run",
    "https://dockerproxy.com"
  ],
  "proxies": {
    "http-proxy": "http://10.0.33.68:7897",
    "https-proxy": "http://10.0.33.68:7897",
    "no-proxy": "localhost,127.0.0.1,10.0.0.0/8,172.16.0.0/12,192.168.0.0/16,*.moyoung.com,*.volces.com"
  }
}
JSON
    cat /etc/docker/daemon.json
    kill -TERM $(pidof dockerd) 2>/dev/null
  ' 2>&1 | tail -22

echo
echo "===== 2. 等重启 ====="
sleep 12
for i in $(seq 1 25); do
  $D info >/dev/null 2>&1 && { echo "就绪($((i*3))s)"; break; }
  sleep 3
done
sleep 3

echo
echo "===== 3. 验证镜像源 ====="
$D info 2>&1 | grep -iA3 'Registry Mirrors' | head -6

echo
echo "===== 4. 拉镜像 ====="
$D pull --platform linux/arm64 alpine:3.20 2>&1 | tail -5
