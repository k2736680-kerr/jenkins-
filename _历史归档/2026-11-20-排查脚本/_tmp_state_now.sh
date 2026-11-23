#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/1005
export DOCKER_HOST=unix:///run/user/1005/docker.sock

echo "=== 1. 容器 ==="
docker ps -a --format '{{.Names}} | {{.Status}} | {{.Image}}' 2>&1 | grep -i vega || echo NO_VEGA
echo
echo "=== 2. 页面 ==="
for u in /admin/auth/login /admin /admin/face; do
  curl -s -m 8 -o /dev/null -w "$u=%{http_code}\n" "http://127.0.0.1:19999$u"
done
echo
echo "=== 3. 容器内进程身份 ==="
docker exec vega-server bash -lc 'ps -eo user,uid,cmd | head -6' 2>&1
echo
echo "=== 4. 日志可写性 ==="
docker exec vega-server bash -lc 'ls -ld /var/www/html/storage/logs; touch /var/www/html/storage/logs/.t 2>&1 && echo LOG_WRITABLE || echo LOG_NOT_WRITABLE; rm -f /var/www/html/storage/logs/.t' 2>&1
echo
echo "=== 5. 宿主机日志属主 ==="
ls -ld /data/logs/vega-server/app /data/logs/vega-server/nginx 2>&1
ls -l /data/logs/vega-server/app 2>/dev/null | head -3
