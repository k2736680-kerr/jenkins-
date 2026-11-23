import sys, paramiko
sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

SSH = ('timeout 60 ssh -i /tmp/prodkey -o BatchMode=yes -o StrictHostKeyChecking=no '
       '-o IdentitiesOnly=yes -o ConnectTimeout=10 deploy@10.0.10.14')

cmd = f'''
echo "############ A. 清理前快照 ############"
docker exec jenkins sh -c '{SSH} "
export XDG_RUNTIME_DIR=/run/user/\\$(id -u)
export DOCKER_HOST=unix:///run/user/\\$(id -u)/docker.sock
echo --- 容器 ---
docker ps -a --format \\"{{{{.Names}}}} | {{{{.Status}}}} | {{{{.Image}}}}\\" | grep -i vega || echo NONE
echo --- stack 目录 ---
ls -la /data/stacks/vega-server/
echo --- 旧镜像占空间 ---
docker system df | head -3
" 2>&1'

echo
echo "############ B. 执行清理 ############"
docker exec jenkins sh -c '{SSH} "
export XDG_RUNTIME_DIR=/run/user/\\$(id -u)
export DOCKER_HOST=unix:///run/user/\\$(id -u)/docker.sock

echo [1] 删除残留容器
docker rm -f vega-php vega-nginx vega-server 2>&1 | head -5

echo [2] 删除旧 compose 和 nginx.conf（新方案由脚本生成/进镜像）
rm -f /data/stacks/vega-server/docker-compose.yaml
rm -f /data/stacks/vega-server/nginx.conf
echo cleaned

echo [3] 确认 stack 目录只剩必要文件
ls -la /data/stacks/vega-server/

echo [4] 确认无 vega 容器
docker ps -a --format \\"{{{{.Names}}}} | {{{{.Status}}}}\\" | grep -i vega || echo NO_VEGA
" 2>&1'
'''

_, out, err = c.exec_command(cmd, timeout=400)
print(out.read().decode('utf-8', 'replace'))
e = err.read().decode('utf-8', 'replace')
if e.strip():
    print('STDERR:', e[:400])
c.close()