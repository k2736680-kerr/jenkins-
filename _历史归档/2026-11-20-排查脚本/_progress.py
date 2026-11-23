import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

measure = '''#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/$(id -u)
export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock
D=/home/deploy/.local/share/docker
a=$(du -sk $D 2>/dev/null | cut -f1)
sleep 15
b=$(du -sk $D 2>/dev/null | cut -f1)
delta=$((b - a))
echo "=== 进度 ==="
echo "已下载: $((b / 1024)) MB / 468 MB"
if [ "$delta" -gt 0 ]; then
  sp=$((delta / 15))
  echo "速度: ${sp} KB/s"
  remain=$(( (468 * 1024) - b ))
  [ "$remain" -lt 0 ] && remain=0
  [ "$sp" -gt 0 ] && echo "剩余约: $((remain / sp / 60)) 分钟"
else
  echo "15秒无增长 —— 可能已完成"
fi
echo
echo "=== pull 进程 ==="
pgrep -af "docker pull" | head -1 || echo "已结束"
echo
echo "=== 镜像 ==="
docker images --format "{{.Repository}}:{{.Tag}} | {{.Size}}" | grep php-runtime || echo "尚未完成"
echo
echo "=== 日志尾 ==="
tail -5 /tmp/pull.log 2>/dev/null
'''

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

sftp = c.open_sftp()
with sftp.file('/tmp/pm.sh', 'w') as f:
    f.write(measure)
sftp.close()
c.exec_command('docker cp /tmp/pm.sh jenkins:/tmp/pm.sh', timeout=60)[1].read()

drv = '''#!/bin/bash
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  /tmp/pm.sh deploy@10.0.10.14:/tmp/pm.sh
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  deploy@10.0.10.14 "bash /tmp/pm.sh"
'''
sftp = c.open_sftp()
with sftp.file('/tmp/pmdrv.sh', 'w') as f:
    f.write(drv)
sftp.close()
c.exec_command('docker cp /tmp/pmdrv.sh jenkins:/tmp/pmdrv.sh', timeout=60)[1].read()

_, o, e = c.exec_command('docker exec jenkins bash /tmp/pmdrv.sh', timeout=180)
print(o.read().decode('utf-8', 'replace'))
er = e.read().decode('utf-8', 'replace')
if er.strip() and 'Authorized' not in er:
    print('STDERR:', er[:300])
c.close()
