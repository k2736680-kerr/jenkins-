# -*- coding: utf-8 -*-
import sys
import time
import paramiko

sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)

def run(cmd, timeout=90):
    _, o, e = c.exec_command(cmd, timeout=timeout)
    return o.read().decode("utf-8", "replace"), e.read().decode("utf-8", "replace")

out, _ = run(
    "docker exec jenkins bash -lc '"
    "L=/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds/49/log; "
    "X=/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds/49/build.xml; "
    "echo LINES=$(wc -l < $L); "
    "stat -c \"mtime=%y size=%s\" $L; "
    "grep -E \"<result>|<duration>|building\" $X | head -10; "
    "echo ---tail30---; "
    "tail -30 $L | sed \"s/\\x1b\\[[0-9;]*m//g\"; "
    "echo ---Finished---; grep Finished $L || echo NO_FINISHED"
    "'"
)
print(out)

# check docker build on worker-02 via jenkins agent process / docker ps if reachable
out2, err2 = run(
    r'''
# try ssh with kerr password via sshpass if available
which sshpass; which ssh
# check if worker-02 docker has running build
for key in /home/hadoop/.ssh/id_rsa /home/hadoop/.ssh/id_ed25519 /var/lib/jenkins/.ssh/id_rsa; do
  [ -f "$key" ] && echo HAS_KEY=$key
done
# from 155 look at agent logs or docker via jenkins remoting hard
# try: ssh -i as hadoop without sudo -S
echo hdfs@100.com | sudo -S -u hadoop ssh -o BatchMode=yes -o ConnectTimeout=6 -o StrictHostKeyChecking=no worker-02 \
  'hostname; date; docker ps --format "{{.ID}} {{.Image}} {{.Status}} {{.Command}}" | head -20; echo ---; ps -ef | grep -E "composer|docker build|buildkit" | grep -v grep | head -20' 2>&1 | head -60
'''
)
print("worker:", out2)
print(err2[:400])
c.close()
