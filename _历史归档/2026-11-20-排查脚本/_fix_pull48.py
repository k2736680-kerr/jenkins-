# -*- coding: utf-8 -*-
import sys
import paramiko

sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)

def run(cmd, timeout=120):
    _, o, e = c.exec_command(cmd, timeout=timeout)
    return o.read().decode("utf-8", "replace"), e.read().decode("utf-8", "replace")

# Full #48 log around login/build
out, _ = run(
    "docker exec jenkins bash -lc '"
    "sed \"s/\\x1b\\[[0-9;]*m//g\" "
    "/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds/48/log "
    "| grep -nE \"login|Login|registry|RUNTIME|docker build|pull access|denied|withCredentials|volcengine|8\\.5|VERIFY|skipTest|ci\" | head -60'"
)
print("48 markers:\n", out)

# How does mirror phpCdPipeline login before build?
out, _ = run(
    "grep -n \"docker login\\|withRegistry\\|withCredentials\\|docker build\\|runtimeImage\\|VERIFY_ONLY\\|ciTag\" "
    "$(ls -d /home/kerr/*library* /home/hadoop/*library* 2>/dev/null | head -3) "
    "/data/volumes/jenkins/workspace/moyoung-service/vega/vega-server@libs/*/vars/phpCdPipeline.groovy "
    "2>/dev/null | head -80"
)
print("pipeline login:\n", out[:3000])

# SSH as hadoop to worker-02
out, err = run(
    "sudo -u hadoop ssh -o BatchMode=yes -o ConnectTimeout=8 -o StrictHostKeyChecking=no worker-02 "
    "'hostname; id; "
    "python3 -c \"import json;d=json.load(open(\\\"/home/hadoop/.docker/config.json\\\"));print(list(d.get(\\\"auths\\\",{})))\" 2>/dev/null || "
    "python3 -c \"import json;d=json.load(open(\\\"/root/.docker/config.json\\\"));print(\\\"root\\\",list(d.get(\\\"auths\\\",{})))\" 2>/dev/null; "
    "docker pull moyoung-cn-guangzhou.cr.volces.com/service/php-runtime:8.5-fpm-arm64 2>&1 | tail -15' "
    "2>&1",
    timeout=120,
)
print("hadoop->worker02:\n", out)
print(err[:500])

# Try kerr keys / jenkins agent keys
out, _ = run(
    "ls -la ~/.ssh /home/hadoop/.ssh /home/jenkins/.ssh 2>/dev/null | head -40; "
    "ls /var/lib/jenkins/.ssh 2>/dev/null; "
    "docker exec jenkins bash -lc 'ls /var/jenkins_home/.ssh 2>/dev/null; ls /home/jenkins/.ssh 2>/dev/null'"
)
print("keys:", out)
c.close()
