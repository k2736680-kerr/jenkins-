import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

# 检查脚本：查日志 + 镜像 + 磁盘
check = '''#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/$(id -u)
export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock
echo "=== pull 进程 ==="
pgrep -af "docker pull" | head -2 || echo NO_PROC
echo
echo "=== 日志尾部 ==="
tail -8 /tmp/pull.log 2>/dev/null || echo NO_LOG
echo
echo "=== 镜像 ==="
docker images --format "{{.Repository}}:{{.Tag}} | {{.Size}}" | grep php-runtime || echo NOT_YET
echo
echo "=== 磁盘 ==="
docker system df | tail -2
'''

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

sftp = c.open_sftp()
with sftp.file('/tmp/check-pull.sh', 'w') as f:
    f.write(check)
sftp.close()

driver = '''#!/bin/bash
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  /tmp/check-pull.sh deploy@10.0.10.14:/tmp/check-pull.sh
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  deploy@10.0.10.14 "chmod +x /tmp/check-pull.sh; bash /tmp/check-pull.sh"
'''
sftp = c.open_sftp()
with sftp.file('/tmp/check-driver.sh', 'w') as f:
    f.write(driver)
sftp.close()

for f in ['check-pull.sh', 'check-driver.sh']:
    c.exec_command(f'docker cp /tmp/{f} jenkins:/tmp/{f}', timeout=60)[1].read()

_, o, e = c.exec_command('docker exec jenkins bash /tmp/check-driver.sh', timeout=180)
print(o.read().decode('utf-8', 'replace'))
er = e.read().decode('utf-8', 'replace')
if er.strip() and 'Authorized' not in er:
    print('STDERR:', er[:400])
c.close()