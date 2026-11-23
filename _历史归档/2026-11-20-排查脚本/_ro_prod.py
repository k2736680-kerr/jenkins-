import sys, paramiko
sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

cmd = r'''
echo "############ 1. 昨晚留下的 prod key 是否还在 ############"
docker exec jenkins sh -c 'ls -la /tmp/prodkey 2>/dev/null && head -1 /tmp/prodkey' 2>&1

echo
echo "############ 2. 用它连正式服（只读） ############"
docker exec jenkins sh -c '
timeout 15 ssh -i /tmp/prodkey -o BatchMode=yes -o StrictHostKeyChecking=no \
  -o IdentitiesOnly=yes -o ConnectTimeout=10 deploy@10.0.10.14 \
  "echo CONNECTED; whoami; uname -m; docker version --format \"{{.Server.Version}}\" 2>&1 | head -1" 2>&1 | head -6
'

echo
echo "############ 3. 正式服上的 vega 现状（只读） ############"
docker exec jenkins sh -c '
timeout 25 ssh -i /tmp/prodkey -o BatchMode=yes -o StrictHostKeyChecking=no \
  -o IdentitiesOnly=yes -o ConnectTimeout=10 deploy@10.0.10.14 \
  "export XDG_RUNTIME_DIR=/run/user/\$(id -u); export DOCKER_HOST=unix:///run/user/\$(id -u)/docker.sock;
   echo \"--- /data/stacks/vega-server ---\"; ls -la /data/stacks/vega-server/ 2>&1 | head -12;
   echo \"--- .env ---\"; ls -l /data/stacks/vega-server/.env 2>&1;
   echo \"--- current-image ---\"; cat /data/stacks/vega-server/current-image 2>&1;
   echo \"--- 容器 ---\"; docker ps -a --format \"{{.Names}} | {{.Status}}\" 2>&1 | grep -i vega || echo NO_VEGA;
   echo \"--- 端口 ---\"; ss -lnt 2>/dev/null | grep -E \":(19999|9000) \" || echo NO_PORT;
   echo \"--- 镜像 ---\"; docker images 2>&1 | grep -i vega | head -5 || echo NO_IMG" 2>&1 | head -40
'
'''

_, out, err = c.exec_command(cmd, timeout=300)
print(out.read().decode('utf-8', 'replace'))
e = err.read().decode('utf-8', 'replace')
if e.strip():
    print('STDERR:', e[:400])
c.close()