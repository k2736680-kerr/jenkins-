import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

script = r'''#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/$(id -u)
export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock

echo "########## 1. 是否有构建在跑 ##########"
pgrep -af "docker build" | head -2 || echo "  无构建进程"

echo
echo "########## 2. 工作目录状态 ##########"
ls -la /tmp/vega-real/ 2>/dev/null | head -8
echo "--- Dockerfile 的 ignore 参数 ---"
grep -c "ignore-platform-req=php" /tmp/vega-real/docker/8.2-fpm/Dockerfile 2>/dev/null || echo 0

echo
echo "########## 3. 构建日志尾部 ##########"
tail -25 /tmp/build.log 2>/dev/null || echo "  无构建日志"

echo
echo "########## 4. 镜像结果 ##########"
docker images --format "{{.Repository}}:{{.Tag}} | {{.Size}} | {{.CreatedSince}}" | grep -i "vega-server" || echo "  无 vega 镜像"

echo
echo "########## 5. 磁盘 ##########"
docker system df | head -3
'''

sftp = c.open_sftp()
with sftp.file('/tmp/prog.sh', 'w') as f:
    f.write(script)
sftp.close()
c.exec_command('docker cp /tmp/prog.sh jenkins:/tmp/prog.sh', timeout=60)[1].read()

drv = '''#!/bin/bash
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  /tmp/prog.sh deploy@10.0.10.14:/tmp/prog.sh
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  deploy@10.0.10.14 "bash /tmp/prog.sh"
'''
sftp = c.open_sftp()
with sftp.file('/tmp/progdrv.sh', 'w') as f:
    f.write(drv)
sftp.close()
c.exec_command('docker cp /tmp/progdrv.sh jenkins:/tmp/progdrv.sh', timeout=60)[1].read()

_, o, e = c.exec_command('docker exec jenkins bash /tmp/progdrv.sh', timeout=250)
print(o.read().decode('utf-8', 'replace'))
er = e.read().decode('utf-8', 'replace')
if er.strip() and 'Authorized' not in er:
    print('STDERR:', er[:300])
c.close()
