import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

clean = '''#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/$(id -u)
export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock

echo "########## 1. 停掉所有 pull 进程 ##########"
pkill -f "docker pull" 2>/dev/null && echo "  已停 pull 进程" || echo "  无 pull 进程"

echo
echo "########## 2. 清理未完成的下载缓存 ##########"
# docker 会在 pull 中断后留下未完成的 layer，用 builder prune 清不掉，
# 但 docker system prune 可以
docker system df | head -3

echo
echo "########## 3. 清理前镜像清单 ##########"
docker images --format '{{.Repository}}:{{.Tag}} | {{.Size}}'

echo
echo "########## 4. 删除测试镜像 ##########"
docker rmi -f moyoung-cn-guangzhou.cr.volces.com/service/vega-server:r6-test 2>&1 | tail -1

echo
echo "########## 5. 清理构建缓存（保留基础镜像）##########"
docker builder prune -af 2>&1 | tail -2

echo
echo "########## 6. 清理后状态 ##########"
echo "--- 镜像 ---"
docker images --format '{{.Repository}}:{{.Tag}} | {{.Size}}'
echo "--- 容器 ---"
docker ps -a --format '{{.Names}} | {{.Status}}' || echo "  无容器"
echo "--- 磁盘 ---"
docker system df | head -3
echo "--- 工作目录 ---"
rm -rf /tmp/vega-build 2>/dev/null && echo "  已删 /tmp/vega-build"
echo "--- stack ---"
ls -la /data/stacks/vega-server/
'''

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

sftp = c.open_sftp()
with sftp.file('/tmp/clean.sh', 'w') as f:
    f.write(clean)
sftp.close()
c.exec_command('docker cp /tmp/clean.sh jenkins:/tmp/clean.sh', timeout=60)[1].read()

drv = '''#!/bin/bash
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  /tmp/clean.sh deploy@10.0.10.14:/tmp/clean.sh
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  deploy@10.0.10.14 "bash /tmp/clean.sh"
'''
sftp = c.open_sftp()
with sftp.file('/tmp/cleandrv.sh', 'w') as f:
    f.write(drv)
sftp.close()
c.exec_command('docker cp /tmp/cleandrv.sh jenkins:/tmp/cleandrv.sh', timeout=60)[1].read()

_, o, e = c.exec_command('docker exec jenkins bash /tmp/cleandrv.sh', timeout=400)
print(o.read().decode('utf-8', 'replace'))
er = e.read().decode('utf-8', 'replace')
if er.strip() and 'Authorized' not in er:
    print('STDERR:', er[:400])
c.close()
