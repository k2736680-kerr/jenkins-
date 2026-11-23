# -*- coding: utf-8 -*-
"""正式机冒烟：r18 supervisor 单容器。"""
import io
import os
import sys
import tarfile
import time
import paramiko

sys.stdout.reconfigure(encoding="utf-8")
ROOT = os.path.dirname(os.path.abspath(__file__))
DING = os.path.join(ROOT, "定稿")


def add_text(tar, name, text, mode=0o644):
    data = text.encode("utf-8")
    info = tarfile.TarInfo(name=name)
    info.size = len(data)
    info.mode = mode
    info.mtime = int(time.time())
    tar.addfile(info, io.BytesIO(data))


def read_ding(name):
    with open(os.path.join(DING, name), "r", encoding="utf-8") as f:
        return f.read()


DF = r'''ARG RUNTIME_IMAGE=moyoung-cn-guangzhou.cr.volces.com/service/php-runtime:8.5-fpm-arm64
FROM ${RUNTIME_IMAGE}
ENV DEBIAN_FRONTEND=noninteractive
RUN set -eux; apt-get update; \
    apt-get install -y --no-install-recommends nginx supervisor; \
    rm -rf /var/lib/apt/lists/*; nginx -v; supervisord --version
WORKDIR /var/www/html
RUN mkdir -p public storage/app/public storage/logs bootstrap/cache \
  storage/framework/cache storage/framework/sessions storage/framework/views
COPY public/index.php /var/www/html/public/index.php
COPY nginx.conf /etc/nginx/nginx.conf
COPY default.conf /etc/nginx/conf.d/default.conf
COPY php-fpm.conf /usr/local/etc/php-fpm.d/zzz-app.conf
COPY supervisord.conf /etc/supervisor/supervisord.conf
COPY start-container /usr/local/bin/start-container
COPY fatal-watchdog /usr/local/bin/fatal-watchdog
RUN chmod 755 /usr/local/bin/start-container /usr/local/bin/fatal-watchdog \
 && rm -f /etc/nginx/sites-enabled/default && rm -rf /etc/supervisor/conf.d
USER 0:0
EXPOSE 80
ENTRYPOINT ["/usr/local/bin/start-container"]
'''

INDEX = r'''<?php
header('Content-Type: text/plain; charset=utf-8');
echo "SUPERVISOR_SMOKE_OK\n";
echo "php=" . PHP_VERSION . "\n";
echo "sapi=" . php_sapi_name() . "\n";
'''

REMOTE = r'''#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/$(id -u)
export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock
set -euo pipefail
OUT=supervisor-smoke:r18
NAME=supervisor-smoke
PORT=19889
WORK=/tmp/supervisor-smoke-src
rm -rf "$WORK" && mkdir -p "$WORK" && tar xzf /tmp/supervisor-smoke.tar.gz -C "$WORK"
cd "$WORK"
echo "### build ###"
docker build -t "$OUT" . > /tmp/supervisor-smoke-build.log 2>&1 || { tail -50 /tmp/supervisor-smoke-build.log; exit 1; }
tail -5 /tmp/supervisor-smoke-build.log
docker rm -f "$NAME" 2>/dev/null || true
echo "### run ###"
docker run -d --name "$NAME" -p ${PORT}:80 -e LOG_CHANNEL=stderr "$OUT"
sleep 5
docker inspect -f 'Running={{.State.Running}}' "$NAME"
docker logs "$NAME" 2>&1 | tail -40
docker exec "$NAME" supervisorctl -c /etc/supervisor/supervisord.conf status || true
CODE=$(curl -s -m 5 -o /tmp/s.out -w '%{http_code}' http://127.0.0.1:${PORT}/ || true)
echo "http=$CODE"
cat /tmp/s.out
echo "$CODE" | grep -q 200
grep -q SUPERVISOR_SMOKE_OK /tmp/s.out
echo "### kill php-fpm master repeatedly ###"
for i in 1 2 3 4 5 6 7 8 9 10 11 12; do
  docker exec "$NAME" sh -c "kill -9 \$(ps -eo pid,cmd | awk '/php-fpm: master/{print \$1; exit}')" 2>/dev/null || true
  sleep 2
  RUN=$(docker inspect -f '{{.State.Running}}' "$NAME" 2>/dev/null || echo false)
  echo "kill#$i running=$RUN"
  if [ "$RUN" != "true" ]; then
    echo "SMOKE_OK http+fatal-exit"
    docker rm -f "$NAME" >/dev/null 2>&1 || true
    exit 0
  fi
done
echo "SMOKE_PARTIAL http_ok but container stayed up"
docker rm -f "$NAME" >/dev/null 2>&1 || true
exit 0
'''

buf = io.BytesIO()
with tarfile.open(fileobj=buf, mode="w:gz") as tar:
    add_text(tar, "Dockerfile", DF)
    add_text(tar, "public/index.php", INDEX)
    add_text(tar, "nginx.conf", read_ding("nginx.conf"))
    add_text(tar, "default.conf", read_ding("default.conf"))
    add_text(tar, "php-fpm.conf", read_ding("php-fpm.conf"))
    add_text(tar, "supervisord.conf", read_ding("supervisord.conf"))
    add_text(tar, "start-container", read_ding("start-container"), 0o755)
    add_text(tar, "fatal-watchdog", read_ding("fatal-watchdog"), 0o755)

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)
sftp = c.open_sftp()
with sftp.file("/tmp/supervisor-smoke.tar.gz", "wb") as f:
    f.write(buf.getvalue())
with sftp.file("/tmp/supervisor-smoke-run.sh", "w") as f:
    f.write(REMOTE)
sftp.close()
_, o, e = c.exec_command(
    "docker cp /tmp/supervisor-smoke.tar.gz jenkins:/tmp/supervisor-smoke.tar.gz && "
    "docker cp /tmp/supervisor-smoke-run.sh jenkins:/tmp/supervisor-smoke-run.sh && "
    "docker exec jenkins bash -lc '"
    "scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes "
    "/tmp/supervisor-smoke.tar.gz /tmp/supervisor-smoke-run.sh deploy@10.0.10.14:/tmp/ && "
    "ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes "
    "deploy@10.0.10.14 bash /tmp/supervisor-smoke-run.sh'",
    timeout=2400,
)
print(o.read().decode("utf-8", "replace"))
err = e.read().decode("utf-8", "replace")
if err.strip():
    print("STDERR:", err[:800])
c.close()
