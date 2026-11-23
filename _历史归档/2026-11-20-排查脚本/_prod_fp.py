import sys, paramiko
sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

cmd = r'''
echo "=== 正式服镜像的 config digest（内容指纹）==="
docker exec jenkins sh -c '
timeout 60 ssh -i /tmp/prodkey -o BatchMode=yes -o StrictHostKeyChecking=no \
  -o IdentitiesOnly=yes -o ConnectTimeout=8 deploy@10.0.10.14 "
export XDG_RUNTIME_DIR=/run/user/\$(id -u)
export DOCKER_HOST=unix:///run/user/\$(id -u)/docker.sock
for img in \$(docker images --format \"{{.Repository}}:{{.Tag}}\" | grep -i vega); do
  echo \"--- \$img ---\"
  docker inspect \"\$img\" --format \"  config   : {{.Id}}{{println}}  arch     : {{.Architecture}}{{println}}  created  : {{.Created}}{{println}}  RepoDigest: {{json .RepoDigests}}\"
done
" 2>&1 | tail -25'
'''

_, out, err = c.exec_command(cmd, timeout=300)
print(out.read().decode('utf-8', 'replace'))
c.close()