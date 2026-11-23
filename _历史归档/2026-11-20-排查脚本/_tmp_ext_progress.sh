#!/bin/bash
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
D=/opt/homebrew/bin/docker

echo "===== 容器内正在编译什么 ====="
$D exec php-build bash -c 'ps -eo etime,pcpu,cmd 2>/dev/null | grep -E "cc1|make|configure|phpize|pecl" | grep -v grep | head -5 | cut -c1-100' 2>&1 | tail -6

echo
echo "===== 已装好的扩展 ====="
$D exec php-build bash -c 'php -m 2>/dev/null | grep -E "^(grpc|redis|imagick|zip|intl|gd|bcmath|soap|pdo_mysql|pdo_pgsql|opcache)$" | tr "\n" " "' 2>&1 | tail -2

echo
echo "===== 编译日志尾部 ====="
$D exec php-build bash -c 'ls -t /tmp/ext_*.log /tmp/pecl_*.log 2>/dev/null | head -1 | xargs -r tail -4' 2>&1 | tail -6
