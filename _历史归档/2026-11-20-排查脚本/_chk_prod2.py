import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

check = '''#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/$(id -u)
export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock
echo "=== 1. pull 进程是否在跑 ==="
pgrep -af "docker pull" | head -3 || echo "NO_PULL_PROC"
echo
echo "=== 2. 日志尾部 ==="
tail -12 /tmp/pull.log 2>/dev/null || echo "NO_LOG"
echo
echo "=== 3. 镜像是否到位 ==="
docker images --format "{{.Repository}}:{{.Tag}} | {{.Size}}" | grep php-runtime || echo "NOT_YET"
echo
echo "=== 4. 磁盘占用 ==="
docker system df | head -3
echo
echo "=== 5. 下载落盘情况（/var/lib/docker 大小变化）==="
du -sh /var/lib/docker 2>/dev/null || du -sh ~/.local/share/docker 2>/dev/null || echo "无法读取"
'''

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

sftp = c.open_sftp()
with sftp.file('/tmp/chk.sh', 'w') as f:
    f.write(check)
sftp.close()
c.exec_command('docker cp /tmp/chk.sh jenkins:/tmp/chk.sh', timeout=60)[1].read()

driver = '''#!/bin/bash
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  /tmp/chk.sh deploy@10.0.10.14:/tmp/chk.sh
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  deploy@10.0.10.14 "bash /tmp/chk.sh"
'''
sftp = c.open_sftp()
with sftp.file('/tmp/chkdrv.sh', 'w') as f:
    f.write(driver)
sftp.close()
c.exec_command('docker cp /tmp/chkdrv.sh jenkins:/tmp/chkdrv.sh', timeout=60)[1].read()

_, o, e = c.exec_command('docker exec jenkins bash /tmp/chkdrv.sh', timeout=180)
print(o.read().decode('utf-8', 'replace'))
er = e.read().decode('utf-8', 'replace')
if er.strip() and 'Authorized' not in er:
    print('STDERR:', er[:400])
c.close()
