#!/bin/bash
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
D=/opt/homebrew/bin/docker

echo "===== 1. 在 Docker 虚拟机内写 daemon.json ====="
$D run --rm --privileged --pid=host alpine:3.20 \
  nsenter -t 1 -m -u -i -n -p sh -c '
    echo "--- 修改前 ---"
    cat /etc/docker/daemon.json
    echo "--- 写入新配置 ---"
    cat > /etc/docker/daemon.json <<"JSON"
{
  "exec-opts": ["native.cgroupdriver=cgroupfs"],
  "features": { "buildkit": true, "containerd-snapshotter": true },
  "dns": ["10.0.30.155", "223.5.5.5"],
  "proxies": {
    "http-proxy": "http://10.0.2.2:7897",
    "https-proxy": "http://10.0.2.2:7897",
    "no-proxy": "localhost,127.0.0.1,10.0.0.0/8,172.16.0.0/12,192.168.0.0/16,*.moyoung.com,*.volces.com"
  }
}
JSON
    echo "--- 修改后 ---"
    cat /etc/docker/daemon.json
    echo "--- 重启 dockerd ---"
    kill -HUP $(pidof dockerd) 2>/dev/null || echo "HUP 失败"
  ' 2>&1 | tail -30

echo
echo "===== 2. 等待并验证 ====="
sleep 8
$D info 2>&1 | grep -iE 'proxy|dns' | head -5
echo "--- 拉镜像 ---"
$D pull --platform linux/arm64 alpine:3.20 2>&1 | tail -4
