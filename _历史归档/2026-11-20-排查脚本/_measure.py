import sys, time, paramiko

sys.stdout.reconfigure(encoding='utf-8')

measure = '''#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/$(id -u)
export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock
D=/home/deploy/.local/share/docker
a=$(du -sk $D 2>/dev/null | cut -f1)
sleep 20
b=$(du -sk $D 2>/dev/null | cut -f1)
delta=$((b - a))
echo "20秒内增长: ${delta} KB"
if [ "$delta" -gt 0 ]; then
  echo "速度: $((delta / 20)) KB/s"
  remain=$(( (468 * 1024) - b ))
  [ "$remain" -lt 0 ] && remain=0
  echo "已下载: $((b / 1024)) MB / 468 MB"
  echo "剩余约: $((remain / (delta / 20) / 60)) 分钟"
else
  echo "无增长（可能已完成或在等待）"
fi
echo "---"
tail -4 /tmp/pull.log
echo "---"
docker images --format "{{.Repository}}:{{.Tag}}" | grep php-runtime && echo "IMAGE_READY" || echo "still_pulling"
'''

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

sftp = c.open_sftp()
with sftp.file('/tmp/meas.sh', 'w') as f:
    f.write(measure)
sftp.close()
c.exec_command('docker cp /tmp/meas.sh jenkins:/tmp/meas.sh', timeout=60)[1].read()

drv = '''#!/bin/bash
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  /tmp/meas.sh deploy@10.0.10.14:/tmp/meas.sh
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  deploy@10.0.10.14 "bash /tmp/meas.sh"
'''
sftp = c.open_sftp()
with sftp.file('/tmp/measdrv.sh', 'w') as f:
    f.write(drv)
sftp.close()
c.exec_command('docker cp /tmp/measdrv.sh jenkins:/tmp/measdrv.sh', timeout=60)[1].read()

_, o, e = c.exec_command('docker exec jenkins bash /tmp/measdrv.sh', timeout=180)
print(o.read().decode('utf-8', 'replace'))
er = e.read().decode('utf-8', 'replace')
if er.strip() and 'Authorized' not in er:
    print('STDERR:', er[:300])
c.close()
