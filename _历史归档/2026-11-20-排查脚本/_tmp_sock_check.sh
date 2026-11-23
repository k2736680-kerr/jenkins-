#!/bin/bash
echo "=== docker.sock 权限 ==="
ls -l /var/run/docker.sock
echo "=== 我是谁 ==="
id
echo "=== docker 服务状态 ==="
systemctl is-active docker 2>&1
echo "=== 能否 docker ps ==="
docker ps --format '{{.Names}}' 2>&1 | head -3
echo "=== 容器现状 ==="
docker ps -a --format '{{.Names}} {{.Status}}' 2>&1 | grep -i vega || echo CANNOT_QUERY
echo "=== 页面 ==="
curl -s -m 6 -o /dev/null -w "19999=%{http_code}\n" http://127.0.0.1:19999/admin/auth/login
