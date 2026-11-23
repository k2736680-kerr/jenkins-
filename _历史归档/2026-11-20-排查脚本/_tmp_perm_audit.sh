#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/1005
export DOCKER_HOST=unix:///run/user/1005/docker.sock

echo "########## 1. 宿主机目录权限 ##########"
for d in /data/stacks/vega-server /data/volumes/vega-server /data/logs/vega-server; do
  echo "--- $d ---"
  ls -ld "$d" 2>&1
  [ -w "$d" ] && echo "  deploy可写=YES" || echo "  deploy可写=NO"
  ls -ld "$d"/* 2>/dev/null | head -6
done

echo
echo "########## 2. 容器内关键路径可写性 ##########"
docker exec vega-server bash -lc '
for p in /var/www/html/storage/logs /var/www/html/storage/framework/cache /var/www/html/storage/framework/sessions /var/www/html/storage/framework/views /var/www/html/bootstrap/cache /data/logs/nginx /run/php; do
  if [ -w "$p" ]; then echo "WRITABLE  $p"; else echo "NOT_WRITABLE  $p"; fi
done
' 2>&1

echo
echo "########## 3. 容器内目录属主 ##########"
docker exec vega-server bash -lc 'ls -ld /var/www/html/storage /var/www/html/storage/* /var/www/html/bootstrap/cache /data/logs/nginx 2>&1' 2>&1 | head -12

echo
echo "########## 4. 容器内 .env 与 www-data 读取 ##########"
docker exec vega-server bash -lc 'ls -l /var/www/html/.env; su -s /bin/sh www-data -c "head -1 /var/www/html/.env" >/dev/null 2>&1 && echo WWW_DATA_CAN_READ_ENV || echo WWW_DATA_CANNOT_READ_ENV' 2>&1

echo
echo "########## 5. 进程用户 ##########"
docker exec vega-server bash -lc 'ps -eo user,pid,cmd | head -6' 2>&1

echo
echo "########## 6. 页面实测 ##########"
for u in /admin/auth/login /admin; do
  curl -s -m 8 -o /dev/null -w "$u=%{http_code}\n" "http://127.0.0.1:19999$u"
done

echo
echo "########## 7. 应用日志错误 ##########"
docker exec vega-server bash -lc 'f=$(ls -1t /var/www/html/storage/logs/*.log 2>/dev/null | head -1); echo FILE=$f; [ -n "$f" ] && grep -cE "\.ERROR|Permission denied" "$f" 2>/dev/null || echo 0' 2>&1 | tail -3
