#!/bin/bash
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
D=/opt/homebrew/bin/docker

echo "===== 1. Mac 本机 IP ====="
IP=$(ipconfig getifaddr en0 2>/dev/null || ipconfig getifaddr en1 2>/dev/null)
echo "IP=$IP"

echo
echo "===== 2. 用局域网 IP 测代理 ====="
if [ -n "$IP" ]; then
  curl -s -o /dev/null -m 10 -w "lan_proxy=%{http_code}\n" -x http://$IP:7897 https://mirrors.aliyun.com 2>&1
  curl -s -o /dev/null -m 10 -w "lan_dockerhub=%{http_code}\n" -x http://$IP:7897 https://registry-1.docker.io/v2/ 2>&1
fi

echo
echo "===== 3. Docker 里测代理 ====="
$D run --rm alpine:3.20 sh -c '
  apk add --no-cache curl >/dev/null 2>&1
  for h in 192.168.65.254 host.docker.internal 192.168.65.1; do
    code=$(curl -s -o /dev/null -m 10 -w "%{http_code}" -x http://$h:7897 https://mirrors.aliyun.com 2>/dev/null)
    echo "$h:7897 -> ${code:-fail}"
  done
' 2>&1 | tail -5

echo
echo "===== 4. 更新 daemon.json 用正确地址 ====="
$D run --rm --privileged --pid=host alpine:3.20 \
  nsenter -t 1 -m -u -i -n -p sh -c '
    cat > /etc/docker/daemon.json <<"JSON"
{
  "exec-opts": ["native.cgroupdriver=cgroupfs"],
  "features": { "buildkit": true, "containerd-snapshotter": true },
  "proxies": {
    "http-proxy": "http://192.168.65.254:7897",
    "https-proxy": "http://192.168.65.254:7897",
    "no-proxy": "localhost,127.0.0.1,10.0.0.0/8,172.16.0.0/12,192.168.0.0/16,*.moyoung.com,*.volces.com"
  }
}
JSON
    cat /etc/docker/daemon.json
    kill -TERM $(pidof dockerd) 2>/dev/null
  ' 2>&1 | tail -18

echo
echo "===== 5. 等 dockerd 重启并拉镜像 ====="
sleep 15
for i in $(seq 1 20); do
  $D info >/dev/null 2>&1 && break
  sleep 3
done
$D pull --platform linux/arm64 alpine:3.20 2>&1 | tail -5
