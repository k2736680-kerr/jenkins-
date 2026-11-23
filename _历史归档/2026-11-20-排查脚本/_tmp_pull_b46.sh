#!/bin/bash
set -e
REG=moyoung-ap-southeast-1.cr.volces.com
IMG=$REG/service/vega-server:b3c3ab6-b46
echo "=== 1. 155 上拉这个镜像（155 出网正常）==="
timeout 600 docker pull "$IMG" 2>&1 | tail -4
docker images "$IMG" --format '{{.Tag}} {{.Size}}'
echo "=== 2. 打包 ==="
docker save "$IMG" | gzip -1 > /tmp/vega-b46.tar.gz
ls -lh /tmp/vega-b46.tar.gz
