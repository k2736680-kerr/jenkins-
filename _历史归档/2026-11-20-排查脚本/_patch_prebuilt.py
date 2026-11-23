# -*- coding: utf-8 -*-
import sys
import paramiko

sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)

def run(cmd, timeout=90):
    _, o, e = c.exec_command(cmd, timeout=timeout)
    return o.read().decode("utf-8", "replace"), e.read().decode("utf-8", "replace")

local = open(r"d:\AutoTestTools\Projects\jenkins自动化\定稿\app.Dockerfile", encoding="utf-8").read()
sftp = c.open_sftp()
with sftp.file("/tmp/app.Dockerfile.prebuilt", "w") as f:
    f.write(local)
sftp.close()

out, err = run(
    """
set -e
docker cp /tmp/app.Dockerfile.prebuilt jenkins:/tmp/app.Dockerfile.prebuilt
docker exec -u 0 jenkins bash -lc '
set -e
M=/var/jenkins_home/jenkins-library-mirror
cp /tmp/app.Dockerfile.prebuilt $M/resources/vega-server/docker/8.5-fpm/Dockerfile
cd $M
git add resources/vega-server/docker/8.5-fpm/Dockerfile
git -c user.email=ops@local -c user.name=ops commit -m "r18k: skip in-image composer when vendor is prebuilt"
git log -1 --oneline
grep -n PREBUILT_VENDOR resources/vega-server/docker/8.5-fpm/Dockerfile | head
'
"""
)
print(out)
print(err[:400])
c.close()
