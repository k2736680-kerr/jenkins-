# -*- coding: utf-8 -*-
import sys
import paramiko

sys.stdout.reconfigure(encoding="utf-8")

SCRIPT = r'''#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/$(id -u)
export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock
set +e
OUT=systemd-smoke:r17

echo "===== foreground systemd (capture full stderr) ====="
timeout 8 docker run --rm --name sd-fg --privileged --cgroupns=host \
  --tmpfs /run:exec,mode=755 --tmpfs /run/lock --tmpfs /tmp \
  -v /sys/fs/cgroup:/sys/fs/cgroup:rw \
  -e container=docker \
  --entrypoint /lib/systemd/systemd \
  "$OUT" --system --log-level=debug --log-target=console 2>&1 | tail -80
echo "fg_exit=$?"

echo
echo "===== try CAP_SYS_RESOURCE only ====="
timeout 8 docker run --rm --name sd-cap --cgroupns=host \
  --cap-add=SYS_RESOURCE --cap-add=SYS_ADMIN --security-opt seccomp=unconfined \
  --tmpfs /run:exec,mode=755 --tmpfs /run/lock --tmpfs /tmp \
  -v /sys/fs/cgroup:/sys/fs/cgroup:rw \
  -e container=docker \
  --entrypoint /lib/systemd/systemd \
  "$OUT" --log-level=debug --log-target=console 2>&1 | tail -40
echo "cap_exit=$?"

echo
echo "===== ulimit inside rootless privileged ====="
docker run --rm --privileged --entrypoint bash "$OUT" -lc 'ulimit -a; cat /proc/self/status | grep -i Cap; id'

echo
echo "===== compare: supervisor-style entry (php-fpm+nginx shell) ====="
# 不装 supervisor，用简单脚本验证同机容器能跑双进程（对照）
docker rm -f sd-shell 2>/dev/null
docker run -d --name sd-shell -p 19888:80 --entrypoint bash "$OUT" -lc '
  mkdir -p /run/php /var/lib/nginx/*
  php-fpm -F -R &
  exec nginx -g "daemon off;"
'
sleep 3
docker inspect -f 'Running={{.State.Running}}' sd-shell
curl -s -m 3 -o - -w "\nhttp=%{http_code}\n" http://127.0.0.1:19888/ | head -20
docker rm -f sd-shell >/dev/null
'''

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)
sftp = c.open_sftp()
with sftp.file("/tmp/systemd_diag2.sh", "w") as f:
    f.write(SCRIPT)
sftp.close()
_, o, e = c.exec_command(
    "docker cp /tmp/systemd_diag2.sh jenkins:/tmp/systemd_diag2.sh && "
    "docker exec jenkins bash -lc '"
    "scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes "
    "/tmp/systemd_diag2.sh deploy@10.0.10.14:/tmp/ && "
    "ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes "
    "deploy@10.0.10.14 bash /tmp/systemd_diag2.sh'",
    timeout=180,
)
print(o.read().decode("utf-8", "replace"))
err = e.read().decode("utf-8", "replace")
if err.strip():
    print("STDERR:", err[:500])
c.close()
