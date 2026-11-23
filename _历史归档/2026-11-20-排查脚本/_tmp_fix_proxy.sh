#!/bin/bash
set -e
echo "=== 1. 改 compose：显式清空代理变量 ==="
cat > /data/stacks/vega-server/docker-compose.yaml <<'YAML'
services:
  app:
    image: moyoung-ap-southeast-1.cr.volces.com/service/vega-server:b3c3ab6-arm64
    container_name: vega-server
    ports:
      - "19999:80"
    volumes:
      - /data/stacks/vega-server/.env:/run/config/app.env:ro
      - /data/volumes/vega-server/framework:/var/www/html/storage/framework
      - /data/logs/vega-server/app:/var/www/html/storage/logs
      - /data/volumes/vega-server/bootstrap-cache:/var/www/html/bootstrap/cache
      - /data/logs/vega-server/nginx:/var/log/nginx
    environment:
      # 清空镜像里残留的构建期代理，否则 gRPC 会把内网地址发给代理
      HTTP_PROXY: ""
      HTTPS_PROXY: ""
      http_proxy: ""
      https_proxy: ""
      NO_PROXY: "localhost,127.0.0.1,10.0.0.0/8,172.16.0.0/12,192.168.0.0/16,.moyoung.com,.volces.com,host.docker.internal"
      no_proxy: "localhost,127.0.0.1,10.0.0.0/8,172.16.0.0/12,192.168.0.0/16,.moyoung.com,.volces.com,host.docker.internal"
    restart: unless-stopped
    extra_hosts:
      - "host.docker.internal:host-gateway"
    logging:
      driver: json-file
      options:
        max-size: "50m"
        max-file: "5"
YAML
echo "compose 已更新"

echo "=== 2. 重建 ==="
cd /data/stacks/vega-server
docker compose up -d --force-recreate 2>&1 | tail -4
sleep 10

echo "=== 3. 容器内代理变量（应为空）==="
docker exec vega-server bash -lc 'env | grep -iE "^https?_proxy" || echo NO_PROXY_ENV'

echo "=== 4. 容器到 9509 ==="
docker exec vega-server bash -lc 'timeout 4 bash -c "echo > /dev/tcp/host.docker.internal/9509" 2>/dev/null && echo REACHABLE || echo UNREACHABLE'

echo "=== 5. 页面 ==="
curl -s -m 10 -o /dev/null -w "19999=%{http_code}\n" http://127.0.0.1:19999/admin/auth/login
