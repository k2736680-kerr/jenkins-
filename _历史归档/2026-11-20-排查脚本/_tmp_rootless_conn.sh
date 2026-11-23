#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/1005
export DOCKER_HOST=unix:///run/user/1005/docker.sock

echo "=== 1. rootless docker 连通性 ==="
docker info --format 'version={{.ServerVersion}} root={{.DockerRootDir}}' 2>&1 | head -3
echo
echo "=== 2. 当前容器 ==="
docker ps -a --format '{{.Names}} | {{.Status}}' 2>&1 | head -5
echo
echo "=== 3. 已有镜像 ==="
docker images --format '{{.Repository}}:{{.Tag}} {{.Size}}' 2>&1 | head -8
echo
echo "=== 4. 镜像包还在吗 ==="
ls -lh /tmp/vega-*.tar.gz 2>/dev/null || echo NO_TAR
echo
echo "=== 5. 9509 监听 ==="
ss -lnt 2>/dev/null | grep 9509 || echo NOT_LISTENING
echo
echo "=== 6. slirp 宿主机网关是否可达 ==="
timeout 4 bash -c 'echo > /dev/tcp/10.0.2.2/9509' 2>/dev/null && echo GW_REACHABLE || echo GW_UNREACHABLE
