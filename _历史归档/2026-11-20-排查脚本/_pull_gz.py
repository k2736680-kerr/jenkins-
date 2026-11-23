import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

pull = '''#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/$(id -u)
export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock

GZ=moyoung-cn-guangzhou.cr.volces.com
SGP=moyoung-ap-southeast-1.cr.volces.com
IMG_PATH=service/php-runtime:8.2-fpm-arm64
LOG=/tmp/pull-gz.log

echo "=== $(date '+%F %T') 开始 ===" > $LOG

echo "[1] 停掉新加坡的拉取" | tee -a $LOG
pkill -f "ap-southeast-1" 2>/dev/null && echo "  killed sgp pull" | tee -a $LOG

echo "[2] 登录广州" | tee -a $LOG
docker login $GZ -u 'kerr@56313404' -p 'Moyoung0808@' 2>&1 | tail -1 | tee -a $LOG

echo "[3] 从广州拉取" | tee -a $LOG
docker pull --platform linux/arm64 $GZ/$IMG_PATH >> $LOG 2>&1
RC=$?
echo "  rc=$RC" | tee -a $LOG

echo "[4] 结果" | tee -a $LOG
docker images --format "{{.Repository}}:{{.Tag}} | {{.Size}}" | grep php-runtime | tee -a $LOG

echo "[5] 打上新加坡的 tag（保持兼容）" | tee -a $LOG
docker tag $GZ/$IMG_PATH $SGP/$IMG_PATH 2>&1 | tee -a $LOG
docker images --format "{{.Repository}}:{{.Tag}} | {{.Size}}" | grep php-runtime | tee -a $LOG

echo "=== $(date '+%F %T') 结束 ===" | tee -a $LOG
'''

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

sftp = c.open_sftp()
with sftp.file('/tmp/pull-gz.sh', 'w') as f:
    f.write(pull)
sftp.close()
c.exec_command('docker cp /tmp/pull-gz.sh jenkins:/tmp/pull-gz.sh', timeout=60)[1].read()

drv = '''#!/bin/bash
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  /tmp/pull-gz.sh deploy@10.0.10.14:/tmp/pull-gz.sh
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  deploy@10.0.10.14 "bash /tmp/pull-gz.sh"
'''
sftp = c.open_sftp()
with sftp.file('/tmp/pull-gz-drv.sh', 'w') as f:
    f.write(drv)
sftp.close()
c.exec_command('docker cp /tmp/pull-gz-drv.sh jenkins:/tmp/pull-gz-drv.sh', timeout=60)[1].read()

_, o, e = c.exec_command('docker exec jenkins bash /tmp/pull-gz-drv.sh', timeout=600)
print(o.read().decode('utf-8', 'replace'))
er = e.read().decode('utf-8', 'replace')
if er.strip() and 'Authorized' not in er:
    print('STDERR:', er[:400])
c.close()
