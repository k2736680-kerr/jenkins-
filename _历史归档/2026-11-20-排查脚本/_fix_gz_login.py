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

# Find worker-02 and its docker auth
out, _ = run(
    "grep -R \"worker-02\" /home/hadoop/Projects/jenkins-deploy/ 2>/dev/null | head -20; "
    "getent hosts worker-02; cat /etc/hosts | grep -i worker; "
    "docker node ls 2>/dev/null; "
    "ls /home/hadoop/jenkins-agent 2>/dev/null | head"
)
print("find worker:", out[:1500])

# On 155 itself — docker config auths
out, _ = run(
    "echo === kerr docker config ===; "
    "python3 -c \"import json;d=json.load(open('/home/kerr/.docker/config.json'));print(list(d.get('auths',{})))\" 2>/dev/null; "
    "echo === hadoop docker ===; "
    "sudo python3 -c \"import json;d=json.load(open('/home/hadoop/.docker/config.json'));print(list(d.get('auths',{})))\" 2>/dev/null; "
    "echo === rootless? ===; "
    "ls /run/user/*/docker.sock 2>/dev/null; ls /home/hadoop/.docker 2>/dev/null"
)
print(out)

# SSH to worker-02 if it's another host — try common IPs / ssh
out, err = run(
    "for h in worker-02 10.0.30.156 10.0.10.14 10.0.30.14; do "
    "  echo TRY $h; "
    "  ssh -o BatchMode=yes -o ConnectTimeout=5 -o StrictHostKeyChecking=no $h 'hostname; whoami; "
    "    python3 -c \"import json;d=json.load(open(\\\"\\$HOME/.docker/config.json\\\"));print(\\\"auths\\\",list(d.get(\\\"auths\\\",{})))\" 2>/dev/null; "
    "    docker pull moyoung-cn-guangzhou.cr.volces.com/service/php-runtime:8.5-fpm-arm64 2>&1 | tail -5' 2>&1 | head -20; "
    "done",
    timeout=120,
)
print("ssh workers:", out)
print("err:", err[:500])

# Check how pipeline does docker login — library
out, _ = run(
    "grep -R \"docker login\\|cr.volces\\|guangzhou\\|volcengine-registry\" "
    "/home/kerr/jenkins-library-mirror /home/hadoop/jenkins-library* "
    "/data/volumes/jenkins/workspace 2>/dev/null | head -40"
)
print("login in lib:", out[:2000])
c.close()
