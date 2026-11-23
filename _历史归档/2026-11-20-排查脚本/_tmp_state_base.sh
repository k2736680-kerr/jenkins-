#!/bin/bash
pkill -f 'docker build' 2>/dev/null && echo KILLED_BUILD || echo NO_BUILD
echo "=== vega 镜像 ==="
docker images moyoung-ap-southeast-1.cr.volces.com/service/vega-server --format '{{.Tag}} {{.Size}}' | head -8
echo "=== arm64-grpc 扩展 ==="
docker run --rm --platform linux/arm64 --entrypoint php \
  moyoung-ap-southeast-1.cr.volces.com/service/vega-server:b3c3ab6-arm64-grpc -m 2>/dev/null | tr '\n' ' '
echo
echo "=== 系统信息 ==="
docker run --rm --platform linux/arm64 --entrypoint cat \
  moyoung-ap-southeast-1.cr.volces.com/service/vega-server:b3c3ab6-arm64-grpc /etc/os-release 2>/dev/null | head -2
