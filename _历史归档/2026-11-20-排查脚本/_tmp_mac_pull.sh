#!/bin/bash
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
D=/opt/homebrew/bin/docker

echo "=== 1. 用国内镜像源拉 alpine ==="
timeout 120 $D pull docker.m.daocloud.io/library/alpine:3.19 2>&1 | tail -5

echo
echo "=== 2. 拉到了吗 ==="
$D images --format '{{.Repository}}:{{.Tag}} {{.Size}}' 2>&1 | head -6

echo
echo "=== 3. 跑容器验证 ==="
$D run --rm docker.m.daocloud.io/library/alpine:3.19 uname -m 2>&1 | tail -3

echo
echo "=== 4. 试拉火山仓库的 vega 镜像（内网可达？）==="
timeout 60 $D pull moyoung-ap-southeast-1.cr.volces.com/service/vega-server:b3c3ab6-arm64 2>&1 | tail -4
