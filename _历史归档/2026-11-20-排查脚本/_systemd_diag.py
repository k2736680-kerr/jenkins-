# -*- coding: utf-8 -*-
"""诊断 systemd 在 rootless 上为何立刻退出。"""
import sys
import paramiko

sys.stdout.reconfigure(encoding="utf-8")

SCRIPT = r'''#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/$(id -u)
export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock
set +e
NAME=systemd-diag
OUT=systemd-smoke:r17
docker rm -f "$NAME" 2>/dev/null

echo "===== A: privileged + debug systemd ====="
docker run -d --name "$NAME" --privileged --cgroupns=host \
  --stop-signal=SIGRTMIN+3 \
  --tmpfs /run:exec,mode=755 --tmpfs /run/lock --tmpfs /tmp \
  -v /sys/fs/cgroup:/sys/fs/cgroup:rw \
  -e container=docker \
  --entrypoint /lib/systemd/systemd \
  "$OUT" --log-level=debug --log-target=console --unit=multi-user.target
sleep 6
echo "--- inspect ---"
docker inspect -f 'Running={{.State.Running}} Exit={{.State.ExitCode}} Error={{.State.Error}}' "$NAME"
echo "--- logs ---"
docker logs "$NAME" 2>&1 | tail -120
docker rm -f "$NAME" >/dev/null

echo
echo "===== B: privileged + start-container ====="
docker run -d --name "$NAME" --privileged --cgroupns=host \
  --stop-signal=SIGRTMIN+3 \
  --tmpfs /run:exec,mode=755 --tmpfs /run/lock --tmpfs /tmp \
  -v /sys/fs/cgroup:/sys/fs/cgroup:rw \
  -e container=docker -e SYSTEMD_LOG_LEVEL=debug \
  "$OUT"
sleep 6
docker inspect -f 'Running={{.State.Running}} Exit={{.State.ExitCode}}' "$NAME"
docker logs "$NAME" 2>&1 | tail -80
docker rm -f "$NAME" >/dev/null

echo
echo "===== C: check caps / rootless limits ====="
docker run --rm --privileged --entrypoint bash "$OUT" -lc '
  echo "php-fpm: $(command -v php-fpm || true) $(ls /usr/local/sbin/php-fpm 2>/dev/null)"
  echo "systemd: $(ls -l /lib/systemd/systemd)"
  cat /proc/1/cgroup 2>/dev/null | head -5 || true
'
# 看 rootless 是否允许 privileged 真特权
docker info 2>/dev/null | grep -iE 'rootless|Security|Cgroup' | head -20
'''

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)
sftp = c.open_sftp()
with sftp.file("/tmp/systemd_diag.sh", "w") as f:
    f.write(SCRIPT)
sftp.close()
_, o, e = c.exec_command(
    "docker cp /tmp/systemd_diag.sh jenkins:/tmp/systemd_diag.sh && "
    "docker exec jenkins bash -lc '"
    "scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes "
    "/tmp/systemd_diag.sh deploy@10.0.10.14:/tmp/ && "
    "ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes "
    "deploy@10.0.10.14 bash /tmp/systemd_diag.sh'",
    timeout=300,
)
print(o.read().decode("utf-8", "replace"))
err = e.read().decode("utf-8", "replace")
if err.strip():
    print("STDERR:", err[:500])
c.close()
