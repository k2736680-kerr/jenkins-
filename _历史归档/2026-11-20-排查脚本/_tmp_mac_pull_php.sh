#!/bin/bash
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
D=/opt/homebrew/bin/docker

echo "===== 1. 拉官方 php:8.2-fpm（arm64 原生）====="
time $D pull --platform linux/arm64 php:8.2-fpm 2>&1 | tail -5

echo
echo "===== 2. 验证 ====="
$D images php --format '{{.Repository}}:{{.Tag}} {{.Size}}' | head -3
$D run --rm --platform linux/arm64 --entrypoint php php:8.2-fpm -v 2>&1 | head -2
