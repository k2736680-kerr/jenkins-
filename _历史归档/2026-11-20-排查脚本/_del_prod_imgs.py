import sys, paramiko
sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

cmd = r'''
docker exec jenkins sh -c '
timeout 180 ssh -i /tmp/prodkey -o BatchMode=yes -o StrictHostKeyChecking=no \
  -o IdentitiesOnly=yes -o ConnectTimeout=10 deploy@10.0.10.14 "
export XDG_RUNTIME_DIR=/run/user/\$(id -u)
export DOCKER_HOST=unix:///run/user/\$(id -u)/docker.sock
echo [1] 删除所有 vega 镜像
for img in \$(docker images --format \"{{.Repository}}:{{.Tag}}\" | grep -i vega); do
  echo \"  rmi \$img\"
  docker rmi -f \"\$img\" 2>&1 | tail -1
done
echo
echo [2] 确认
echo \"--- 镜像 ---\"
docker images --format \"{{.Repository}}:{{.Tag}}\" | grep -i vega || echo CLEAN_无vega镜像
echo \"--- 容器 ---\"
docker ps -a --format \"{{.Names}}\" | grep -i vega || echo CLEAN_无容器
echo \"--- stack ---\"
ls -la /data/stacks/vega-server/
echo \"--- 磁盘 ---\"
docker system df | head -3
" 2>&1 | tail -30'
'''

_, out, err = c.exec_command(cmd, timeout=600)
print(out.read().decode('utf-8', 'replace'))
c.close()