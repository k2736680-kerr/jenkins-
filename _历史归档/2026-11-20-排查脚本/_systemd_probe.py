# -*- coding: utf-8 -*-
"""探测 155→正式机：rootless docker、基础镜像、cgroup 是否可用。"""
import sys
import paramiko

sys.stdout.reconfigure(encoding="utf-8")

PROBE = r'''#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/$(id -u)
export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock
set +e
echo "=== host ==="
hostname; id; uname -m
echo "=== docker ==="
docker version --format '{{.Server.Version}} {{.Server.Os}}/{{.Server.Arch}}' 2>&1
echo "DOCKER_HOST=$DOCKER_HOST"
ls -l "$XDG_RUNTIME_DIR/docker.sock" 2>&1 | head -1
echo "=== cgroup ==="
mount | grep -E 'cgroup' | head -5
ls -ld /sys/fs/cgroup 2>&1
echo "=== base image ==="
docker images --format '{{.Repository}}:{{.Tag}} {{.ID}} {{.Size}}' \
  | grep -E 'php-runtime|systemd-smoke' | head -20
echo "=== try tiny systemd container ==="
# 用 alpine 不行；直接测能否挂 cgroup 起一个带 systemd 的东西太重
# 先看 docker info rootless
docker info 2>/dev/null | grep -E 'rootless|Cgroup|Security' | head -20
'''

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
with sftp.file("/tmp/systemd_probe.sh", "w") as f:
    f.write(PROBE)
sftp.close()
_, o, e = c.exec_command(
    "docker cp /tmp/systemd_probe.sh jenkins:/tmp/systemd_probe.sh && "
    "docker exec jenkins bash -lc '"
    "scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes "
    "/tmp/systemd_probe.sh deploy@10.0.10.14:/tmp/systemd_probe.sh && "
    "ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes "
    "deploy@10.0.10.14 bash /tmp/systemd_probe.sh"
    "'",
    timeout=120,
)
print(o.read().decode("utf-8", "replace"))
err = e.read().decode("utf-8", "replace")
if err.strip():
    print("STDERR:", err[:800])
c.close()
