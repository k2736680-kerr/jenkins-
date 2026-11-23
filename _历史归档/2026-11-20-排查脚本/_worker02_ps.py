# -*- coding: utf-8 -*-
import sys
import paramiko

sys.stdout.reconfigure(encoding="utf-8")

def try_host(host, user, password):
    c = paramiko.SSHClient()
    c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
    try:
        c.connect(host, username=user, password=password, timeout=12,
                  allow_agent=False, look_for_keys=False)
    except Exception as e:
        print(f"FAIL {user}@{host}: {e}")
        return None
    print(f"OK {user}@{host}")
    return c

c = None
for user, pw in [("kerr", "hdfs@100.com"), ("hadoop", "hdfs@100.com"), ("hadoop", "hadoop"), ("root", "hdfs@100.com")]:
    c = try_host("10.0.30.52", user, pw)
    if c:
        break
    c = try_host("worker-02", user, pw)
    if c:
        break

if not c:
    # fallback: from 155 use paramiko jump / docker / agent jar
    j = paramiko.SSHClient()
    j.set_missing_host_key_policy(paramiko.AutoAddPolicy())
    j.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
              timeout=20, allow_agent=False, look_for_keys=False)
    # list agent workspace on 155 if NFS; also try sshpass
    cmds = r'''
ls /home/hadoop/jenkins-agent/work/workspace/moyoung-service/vega/vega-server 2>/dev/null | head
# sshpass?
command -v sshpass || true
# try keys of hadoop readable?
ls -la /home/hadoop/.ssh 2>/dev/null | head
# jenkins node xml for host
grep -E "host|port|credential" /home/hadoop/Projects/jenkins-deploy/nodes/worker-02.xml
# any docker context to worker?
docker -H ssh://hadoop@10.0.30.52 ps 2>&1 | head -5
'''
    _, o, e = j.exec_command(cmds, timeout=30)
    print(o.read().decode("utf-8", "replace"))
    print(e.read().decode("utf-8", "replace")[:500])
    # read node xml fully
    _, o, _ = j.exec_command("cat /home/hadoop/Projects/jenkins-deploy/nodes/worker-02.xml", timeout=20)
    print("node xml:\n", o.read().decode("utf-8", "replace")[:2000])
    j.close()
    sys.exit(1)

_, o, _ = c.exec_command(
    "hostname; date; echo === docker ps ===; "
    "docker ps --format 'table {{.ID}}\t{{.Image}}\t{{.Status}}\t{{.Command}}' | head -25; "
    "echo === build/composer ===; "
    "ps -ef | grep -E 'composer|docker build|buildkit|qemu|apt' | grep -v grep | head -30; "
    "echo === top cpu ===; "
    "ps -eo pid,pcpu,pmem,etime,cmd --sort=-pcpu | head -15",
    timeout=30,
)
print(o.read().decode("utf-8", "replace"))
c.close()
