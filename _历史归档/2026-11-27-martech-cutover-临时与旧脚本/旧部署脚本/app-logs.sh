#!/bin/bash
# 只允许查看固定行数的测试环境日志。不接受其他参数。
set -euo pipefail
lines="${1:-100}"
case "$lines" in
  100|500) ;;
  *)
    echo "only 100 or 500 lines are allowed"
    exit 2
    ;;
esac
exec docker logs --tail "$lines" martechmng-be
