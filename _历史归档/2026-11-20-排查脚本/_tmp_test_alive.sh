#!/bin/bash
echo "=== 测试服是否仍正常 ==="
docker ps --filter name=vega-server --format '{{.Names}} {{.Status}}'
curl -s -m 8 -o /dev/null -w "8180=%{http_code}\n" -H "Host: vega.test.moyoung.com" http://127.0.0.1:8180/admin/auth/login
curl -s -m 8 -o /dev/null -w "81=%{http_code}\n" -H "Host: vega.test.moyoung.com" http://127.0.0.1:81/admin/auth/login
echo "=== 测试服容器里有无代理残留 ==="
docker exec vega-server bash -lc 'env | grep -iE "^https?_proxy" || echo NO_PROXY_ENV' 2>&1
