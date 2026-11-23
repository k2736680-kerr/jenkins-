#!/bin/bash
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
D=/opt/homebrew/bin/docker

echo "===== 1. 容器还活着吗 ====="
$D ps -a --filter name=php-build --format '{{.Names}} {{.Status}}'

echo
echo "===== 2. 容器内进程 ====="
$D exec php-build bash -c '
echo "--- 编译器 ---"
ps -eo etime,pcpu,comm 2>/dev/null | grep -E "cc1plus|g\+\+|make|pecl|phpize" | head -5
echo "--- 所有 CPU 占用高的 ---"
ps -eo etime,pcpu,comm --sort=-pcpu 2>/dev/null | head -5
' 2>&1 | tail -12

echo
echo "===== 3. 日志文件 ====="
$D exec php-build bash -c 'ls -lt /tmp/*.log 2>/dev/null | head -5' 2>&1 | tail -6

echo
echo "===== 4. pecl grpc 日志最后 10 行 ====="
$D exec php-build bash -c 'tail -10 /tmp/pecl_grpc.log 2>/dev/null || echo 无日志' 2>&1 | tail -12
