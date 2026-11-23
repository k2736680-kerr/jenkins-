#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/1005
export DOCKER_HOST=unix:///run/user/1005/docker.sock

echo "########## 1. 访问那个页面 ##########"
curl -s -m 15 -o /tmp/face.html -w "code=%{http_code} size=%{size_download}\n" \
  "http://127.0.0.1:19999/admin/face?_selector%5Bface_type%5D=0,1"
echo "--- 页面片段 ---"
head -c 600 /tmp/face.html 2>/dev/null
echo
echo "--- 提取异常信息 ---"
grep -oE 'RuntimeException[^<]{0,200}|Permission denied[^<]{0,150}|No such file[^<]{0,150}|Class "[^"]+" not found|SQLSTATE[^<]{0,200}' /tmp/face.html 2>/dev/null | head -8

echo
echo "########## 2. Laravel 日志最近错误 ##########"
docker exec vega-server bash -lc '
f=$(ls -1t /var/www/html/storage/logs/*.log 2>/dev/null | head -1)
echo "FILE=$f"
if [ -n "$f" ]; then
  grep -E "\.ERROR|\.CRITICAL" "$f" 2>/dev/null | tail -6 | cut -c1-250
else
  echo "NO_LOG_FILE"
fi' 2>&1

echo
echo "########## 3. 容器日志 ##########"
docker logs --tail 25 vega-server 2>&1 | grep -vE "^$" | tail -25
