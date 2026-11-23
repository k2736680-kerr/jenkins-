import sys, paramiko
sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

cmd = r'''
echo "############ 155 上所有 vega / php-runtime 镜像 ############"
docker images --format '{{.Repository}}:{{.Tag}} | {{.ID}} | {{.Size}} | {{.CreatedSince}}' \
  | grep -iE 'vega|php-runtime' || echo "NONE"

echo
echo "############ 正式服上所有 vega 镜像 ############"
docker exec jenkins sh -c '
timeout 30 ssh -i /tmp/prodkey -o BatchMode=yes -o StrictHostKeyChecking=no \
  -o IdentitiesOnly=yes -o ConnectTimeout=8 deploy@10.0.10.14 \
  "export XDG_RUNTIME_DIR=/run/user/\$(id -u); export DOCKER_HOST=unix:///run/user/\$(id -u)/docker.sock;
   docker images --format \"{{.Repository}}:{{.Tag}} | {{.ID}} | {{.Size}}\" | grep -iE \"vega|php-runtime\" || echo NONE" 2>&1 | tail -10'
'''

_, out, err = c.exec_command(cmd, timeout=200)
print(out.read().decode('utf-8', 'replace'))
c.close()