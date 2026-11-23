#!/bin/bash
# 只允许查看测试环境健康状态。由 jenkins-ops 通过 sudo 执行。
set -euo pipefail
code=$(curl -sS -m 10 -o /dev/null -w '%{http_code}' http://127.0.0.1:8082/ || true)
echo "http=${code}"
docker inspect martechmng-be --format 'image={{.Config.Image}} status={{.State.Status}}'
case "$code" in
  200|401|404)
    echo "healthy"
    ;;
  *)
    echo "unhealthy"
    exit 1
    ;;
esac
