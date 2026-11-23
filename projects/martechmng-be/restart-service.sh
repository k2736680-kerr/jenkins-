#!/bin/bash
# 只重启测试环境的 martechmng-be。不接受容器名或其他参数。
set -euo pipefail
echo "restart martechmng-be"
docker restart martechmng-be >/dev/null
code=""
for _ in 1 2 3 4 5 6 7 8 9 10 11 12; do
  code=$(curl -sS -m 3 -o /dev/null -w '%{http_code}' http://127.0.0.1:8082/ || true)
  case "$code" in
    200|401|404)
      echo "http=${code}"
      docker inspect martechmng-be --format 'image={{.Config.Image}} status={{.State.Status}}'
      echo "restarted"
      exit 0
      ;;
  esac
  sleep 2
done
echo "http=${code:-none}"
docker inspect martechmng-be --format 'status={{.State.Status}}' || true
echo "restart failed"
exit 1
