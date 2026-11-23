import sys, paramiko
sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

cmd = r'''
docker exec jenkins sh -c '
timeout 90 ssh -i /tmp/prodkey -o BatchMode=yes -o StrictHostKeyChecking=no \
  -o IdentitiesOnly=yes -o ConnectTimeout=10 deploy@10.0.10.14 "
export XDG_RUNTIME_DIR=/run/user/\$(id -u)
export DOCKER_HOST=unix:///run/user/\$(id -u)/docker.sock
echo === 是否还在拉 ===
ps aux | grep -E \"docker pull\" | grep -v grep | head -2 || echo NO_PULL_PROC
echo
echo === 镜像是否已到 ===
docker images --format \"{{.Repository}}:{{.Tag}} | {{.Size}}\" | grep php-runtime || echo NOT_YET
echo
echo === 磁盘（看层是否在落盘）===
docker system df | head -3
" 2>&1 | tail -12'
'''

_, out, err = c.exec_command(cmd, timeout=150)
print(out.read().decode('utf-8', 'replace'))
c.close()