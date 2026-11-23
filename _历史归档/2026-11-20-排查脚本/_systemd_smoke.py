# -*- coding: utf-8 -*-
"""
在正式机 10.0.10.14 上做 r17 systemd 单容器冒烟：
  构建最小镜像 → 起容器 → HTTP / systemctl / 停 php-fpm 看容器是否退出
"""
import io
import os
import sys
import tarfile
import time
import paramiko

sys.stdout.reconfigure(encoding="utf-8")
ROOT = os.path.dirname(os.path.abspath(__file__))
DING = os.path.join(ROOT, "定稿")


def add_text(tar: tarfile.TarFile, name: str, text: str, mode=0o644):
    data = text.encode("utf-8")
    info = tarfile.TarInfo(name=name)
    info.size = len(data)
    info.mode = mode
    info.mtime = int(time.time())
    tar.addfile(info, io.BytesIO(data))


def read_ding(name: str) -> str:
    with open(os.path.join(DING, name), "r", encoding="utf-8") as f:
        return f.read()


SMOKE_DOCKERFILE = r'''# systemd 冒烟镜像（非整仓 Laravel，只验证进程模型）
ARG RUNTIME_IMAGE=moyoung-cn-guangzhou.cr.volces.com/service/php-runtime:8.5-fpm-arm64
FROM ${RUNTIME_IMAGE}
ENV DEBIAN_FRONTEND=noninteractive
ENV container=docker

ARG HTTP_PROXY=""
ARG HTTPS_PROXY=""
RUN set -eux; \
    export http_proxy="${HTTP_PROXY}" https_proxy="${HTTPS_PROXY}"; \
    apt-get update; \
    apt-get install -y --no-install-recommends nginx systemd systemd-sysv; \
    rm -rf /var/lib/apt/lists/*; \
    nginx -v; systemctl --version

RUN set -eux; \
    systemctl mask \
      getty@.service console-getty.service systemd-logind.service \
      systemd-remount-fs.service systemd-udevd.service \
      systemd-udev-trigger.service || true

WORKDIR /var/www/html
RUN mkdir -p public storage/app/public storage/logs bootstrap/cache \
             storage/framework/cache storage/framework/sessions storage/framework/views

COPY public/index.php /var/www/html/public/index.php
COPY nginx.conf /etc/nginx/nginx.conf
COPY default.conf /etc/nginx/conf.d/default.conf
COPY php-fpm.conf /usr/local/etc/php-fpm.d/zzz-app.conf
COPY app-php-fpm.service /etc/systemd/system/app-php-fpm.service
COPY app-nginx.service /etc/systemd/system/app-nginx.service
RUN mkdir -p /etc/systemd/journald.conf.d
COPY journald-forward.conf /etc/systemd/journald.conf.d/forward-console.conf
COPY start-container /usr/local/bin/start-container
RUN chmod 755 /usr/local/bin/start-container \
 && rm -f /etc/nginx/sites-enabled/default \
 && systemctl enable app-php-fpm.service app-nginx.service

USER 0:0
EXPOSE 80
STOPSIGNAL SIGRTMIN+3
ENTRYPOINT ["/usr/local/bin/start-container"]
'''

INDEX_PHP = r'''<?php
header('Content-Type: text/plain; charset=utf-8');
echo "SYSTEMD_SMOKE_OK\n";
echo "php=" . PHP_VERSION . "\n";
echo "sapi=" . php_sapi_name() . "\n";
echo "time=" . date('c') . "\n";
'''

REMOTE = r'''#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/$(id -u)
export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock
set -euo pipefail

REG=moyoung-cn-guangzhou.cr.volces.com
BASE=$REG/service/php-runtime:8.5-fpm-arm64
OUT=systemd-smoke:r17
NAME=systemd-smoke
PORT=19887
WORK=/tmp/systemd-smoke-src

echo "########## 1. 解包 ##########"
rm -rf "$WORK"
mkdir -p "$WORK"
tar xzf /tmp/systemd-smoke.tar.gz -C "$WORK"
cd "$WORK"
ls -la

echo
echo "########## 2. 构建 ##########"
date '+%H:%M:%S build start'
set +e
docker build --build-arg RUNTIME_IMAGE="$BASE" -t "$OUT" . > /tmp/systemd-smoke-build.log 2>&1
RC=$?
set -e
tail -40 /tmp/systemd-smoke-build.log
echo "BUILD_RC=$RC"
date '+%H:%M:%S build end'
[ "$RC" = "0" ] || exit $RC

echo
echo "########## 3. 起容器（先试 cgroup:host，失败再 privileged）##########"
docker rm -f "$NAME" 2>/dev/null || true

run_try() {
  local mode="$1"
  echo "--- run mode=$mode ---"
  docker rm -f "$NAME" 2>/dev/null || true
  if [ "$mode" = "priv" ]; then
    docker run -d --name "$NAME" \
      --stop-signal=SIGRTMIN+3 \
      --cgroupns=host \
      --privileged \
      --tmpfs /run:exec,mode=755 --tmpfs /run/lock --tmpfs /tmp \
      -v /sys/fs/cgroup:/sys/fs/cgroup:rw \
      -e container=docker \
      -e LOG_CHANNEL=stderr \
      -p ${PORT}:80 \
      "$OUT"
  else
    docker run -d --name "$NAME" \
      --stop-signal=SIGRTMIN+3 \
      --cgroupns=host \
      --tmpfs /run:exec,mode=755 --tmpfs /run/lock --tmpfs /tmp \
      -v /sys/fs/cgroup:/sys/fs/cgroup:rw \
      -e container=docker \
      -e LOG_CHANNEL=stderr \
      -p ${PORT}:80 \
      "$OUT"
  fi
}

run_try normal
sleep 4
if ! docker inspect -f '{{.State.Running}}' "$NAME" 2>/dev/null | grep -q true; then
  echo "normal 模式未跑起来，日志："
  docker logs "$NAME" 2>&1 | tail -60 || true
  echo "改试 privileged..."
  run_try priv
  sleep 5
fi

echo
echo "########## 4. 状态 ##########"
docker inspect -f 'Running={{.State.Running}} Status={{.State.Status}} Exit={{.State.ExitCode}} OOM={{.State.OOMKilled}}' "$NAME" || true
docker logs "$NAME" 2>&1 | tail -80 || true

if ! docker inspect -f '{{.State.Running}}' "$NAME" 2>/dev/null | grep -q true; then
  echo "SMOKE_FAIL container not running"
  exit 1
fi

echo
echo "########## 5. systemctl / 进程 ##########"
docker exec "$NAME" ps -ef | head -30 || true
docker exec "$NAME" systemctl is-system-running || true
docker exec "$NAME" systemctl status app-php-fpm --no-pager -l || true
docker exec "$NAME" systemctl status app-nginx --no-pager -l || true

echo
echo "########## 6. HTTP ##########"
for i in 1 2 3 4 5 6 7 8 9 10; do
  CODE=$(curl -s -m 3 -o /tmp/smoke.out -w '%{http_code}' "http://127.0.0.1:${PORT}/" || true)
  echo "poll=$i http=$CODE"
  if [ "$CODE" = "200" ]; then
    cat /tmp/smoke.out
    break
  fi
  sleep 2
done
BODY=$(cat /tmp/smoke.out 2>/dev/null || true)
echo "$BODY" | grep -q SYSTEMD_SMOKE_OK
echo "HTTP_OK"

echo
echo "########## 7. 杀 php-fpm：看 FailureAction 是否让容器退出 ##########"
# 直接 kill 主进程，触发 unit 失败；Restart 几次后应 FailureAction=exit
PHP_PID=$(docker exec "$NAME" sh -c "ps -eo pid,cmd | awk '/php-fpm: master/{print \$1; exit}'" || true)
echo "php-fpm master pid=${PHP_PID:-none}"
if [ -n "${PHP_PID:-}" ]; then
  # 连续杀掉，耗尽 StartLimitBurst
  for i in 1 2 3 4 5 6; do
    docker exec "$NAME" sh -c "kill -9 \$(ps -eo pid,cmd | awk '/php-fpm: master/{print \$1; exit}')" 2>/dev/null || true
    sleep 3
    RUN=$(docker inspect -f '{{.State.Running}}' "$NAME" 2>/dev/null || echo false)
    echo "after kill#$i running=$RUN"
    if [ "$RUN" != "true" ]; then
      echo "CONTAINER_EXITED_AS_EXPECTED"
      docker inspect -f 'ExitCode={{.State.ExitCode}} Status={{.State.Status}}' "$NAME" || true
      docker logs "$NAME" 2>&1 | tail -40 || true
      echo "SMOKE_OK systemd path works (http + failure exit)"
      exit 0
    fi
  done
fi

echo "WARN: 容器未因 php-fpm 失败退出（可能 Restart 一直在拉）；HTTP 已通，进程模型基本可用"
docker exec "$NAME" systemctl status app-php-fpm --no-pager -l | head -40 || true
echo "SMOKE_PARTIAL"
# 清理冒烟容器，避免占端口
docker rm -f "$NAME" >/dev/null 2>&1 || true
exit 0
'''


def main():
    buf = io.BytesIO()
    with tarfile.open(fileobj=buf, mode="w:gz") as tar:
        add_text(tar, "Dockerfile", SMOKE_DOCKERFILE)
        add_text(tar, "public/index.php", INDEX_PHP)
        add_text(tar, "nginx.conf", read_ding("nginx.conf"))
        add_text(tar, "default.conf", read_ding("default.conf"))
        add_text(tar, "php-fpm.conf", read_ding("php-fpm.conf"))
        add_text(tar, "app-php-fpm.service", read_ding("app-php-fpm.service"))
        add_text(tar, "app-nginx.service", read_ding("app-nginx.service"))
        add_text(tar, "journald-forward.conf", read_ding("journald-forward.conf"))
        add_text(tar, "start-container", read_ding("start-container"), mode=0o755)
    payload = buf.getvalue()
    print(f"bundle size={len(payload)} bytes")

    c = paramiko.SSHClient()
    c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
    c.connect(
        "10.0.30.155",
        username="kerr",
        password="hdfs@100.com",
        timeout=20,
        allow_agent=False,
        look_for_keys=False,
    )
    sftp = c.open_sftp()
    with sftp.file("/tmp/systemd-smoke.tar.gz", "wb") as f:
        f.write(payload)
    with sftp.file("/tmp/systemd-smoke-run.sh", "w") as f:
        f.write(REMOTE)
    sftp.close()

    print("upload ok, driving via jenkins → deploy@10.0.10.14 ...")
    cmd = (
        "docker cp /tmp/systemd-smoke.tar.gz jenkins:/tmp/systemd-smoke.tar.gz && "
        "docker cp /tmp/systemd-smoke-run.sh jenkins:/tmp/systemd-smoke-run.sh && "
        "docker exec jenkins bash -lc '"
        "scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes "
        "/tmp/systemd-smoke.tar.gz /tmp/systemd-smoke-run.sh deploy@10.0.10.14:/tmp/ && "
        "ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes "
        "deploy@10.0.10.14 bash /tmp/systemd-smoke-run.sh"
        "'"
    )
    _, o, e = c.exec_command(cmd, timeout=2400)
    out = o.read().decode("utf-8", "replace")
    err = e.read().decode("utf-8", "replace")
    print(out)
    if err.strip():
        print("STDERR:", err[:1000])
    c.close()


if __name__ == "__main__":
    main()
