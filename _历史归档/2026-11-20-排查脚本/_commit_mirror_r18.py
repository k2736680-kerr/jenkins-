# -*- coding: utf-8 -*-
"""file:// 库只认 git commit，必须把 mirror 脏改提交，否则构建仍用旧版。"""
import sys
import paramiko

sys.stdout.reconfigure(encoding="utf-8")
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
script = r'''
set -euo pipefail
LIB=/var/jenkins_home/jenkins-library-mirror
cd "$LIB"
git config user.email "jenkins-r18@local" || true
git config user.name "r18-patch" || true
git status -sb | head -20
git add vars/phpCdPipeline.groovy resources/php resources/vega-server/docker/8.5-fpm
git status -sb | head -40
git commit -m "$(cat <<'EOF'
r18: vega single-container supervisor + skipTestDeploy

- materialize: business-repo first, seed start-container/supervisord/fatal-watchdog
- docker build: RUNTIME_IMAGE + platform
- allow prod without test deploy when skipTestDeploy
- resources for docker/8.5-fpm and php/*
EOF
)" || echo "commit_failed_or_empty"
git log -1 --oneline
git status -sb | head -10
'''
sftp = c.open_sftp()
with sftp.file("/tmp/commit_r18.sh", "w") as f:
    f.write(script)
sftp.close()
_, o, e = c.exec_command(
    "docker cp /tmp/commit_r18.sh jenkins:/tmp/commit_r18.sh && "
    "docker exec -u root jenkins bash /tmp/commit_r18.sh",
    timeout=120,
)
print(o.read().decode("utf-8", "replace"))
print(e.read().decode("utf-8", "replace")[:800])
c.close()
