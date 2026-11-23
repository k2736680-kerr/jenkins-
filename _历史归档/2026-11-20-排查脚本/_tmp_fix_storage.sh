#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/1005
export DOCKER_HOST=unix:///run/user/1005/docker.sock

echo "########## 修复前 ##########"
echo "宿主机 app 目录: $(ls -ld /data/logs/vega-server/app 2>&1)"
docker exec vega-server bash -lc 'ls -ld /var/www/html/storage/logs' 2>&1

echo
echo "########## 修复 1: 宿主机日志目录归 deploy ##########"
# deploy 是 /data/logs/vega-server 的属主，可以删改子目录
rm -rf /data/logs/vega-server/app
mkdir -p /data/logs/vega-server/app
chmod 775 /data/logs/vega-server/app
ls -ld /data/logs/vega-server/app

echo
echo "########## 修复 2: 重建容器让挂载生效 ##########"
cd /data/stacks/vega-server
docker compose up -d --force-recreate 2>&1 | tail -4
sleep 10

echo
echo "########## 验证：容器内可写性 ##########"
docker exec vega-server bash -lc '
for p in /var/www/html/storage/logs /var/www/html/storage/framework/cache /var/www/html/storage/framework/sessions /var/www/html/storage/framework/views /var/www/html/bootstrap/cache /data/logs/nginx; do
  if [ -w "$p" ]; then echo "WRITABLE  $p"; else echo "NOT_WRITABLE  $p"; fi
done
' 2>&1

echo
echo "########## 验证：www-data 实际能写吗 ##########"
docker exec vega-server bash -lc 'su -s /bin/sh www-data -c "echo test > /var/www/html/storage/logs/.wtest && echo WWW_WRITE_OK && rm -f /var/www/html/storage/logs/.wtest" 2>&1' 2>&1

echo
echo "########## 验证：nginx 能写日志吗 ##########"
docker exec vega-server bash -lc 'su -s /bin/sh www-data -c "echo t > /data/logs/nginx/.wtest && echo NGINX_WRITE_OK && rm -f /data/logs/nginx/.wtest" 2>&1' 2>&1

echo
echo "########## 页面 ##########"
for i in $(seq 1 15); do
  code=$(curl -s -m 6 -o /dev/null -w '%{http_code}' http://127.0.0.1:19999/admin/auth/login)
  echo "poll=$i http=$code"
  case "$code" in 200) break ;; esac
  sleep 3
done

echo
echo "########## 实际产生日志了吗 ##########"
curl -s -m 8 -o /dev/null http://127.0.0.1:19999/admin/auth/login
sleep 2
docker exec vega-server bash -lc 'ls -l /var/www/html/storage/logs/ 2>&1 | head -5' 2>&1
ls -l /data/logs/vega-server/app/ 2>&1 | head -5
