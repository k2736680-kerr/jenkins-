import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

push = r'''#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/$(id -u)
export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock
set -o pipefail

REG=moyoung-cn-guangzhou.cr.volces.com
IMG=$REG/service/vega-server:b3c3ab6-r11-arm64

echo "########## 1. 确认镜像存在 ##########"
docker images --format "{{.Repository}}:{{.Tag}} | {{.Size}}" | grep r11

echo
echo "########## 2. 登录广州仓库 ##########"
docker login $REG -u 'kerr@56313404' -p 'Moyoung0808@' 2>&1 | tail -1

echo
echo "########## 3. 推送 ##########"
date '+%H:%M:%S start'
docker push $IMG 2>&1 | tail -8
RC=$?
date '+%H:%M:%S end'
echo "PUSH_RC=$RC"

echo
echo "########## 4. 验证（查仓库里的 digest）##########"
docker manifest inspect $IMG 2>&1 | head -12
'''

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

sftp = c.open_sftp()
with sftp.file('/tmp/push11.sh', 'w') as f:
    f.write(push)
sftp.close()
c.exec_command('docker cp /tmp/push11.sh jenkins:/tmp/push11.sh', timeout=60)[1].read()

drv = '''#!/bin/bash
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  /tmp/push11.sh deploy@10.0.10.14:/tmp/push11.sh
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  deploy@10.0.10.14 "bash /tmp/push11.sh"
'''
sftp = c.open_sftp()
with sftp.file('/tmp/push11drv.sh', 'w') as f:
    f.write(drv)
sftp.close()
c.exec_command('docker cp /tmp/push11drv.sh jenkins:/tmp/push11drv.sh', timeout=60)[1].read()

_, o, e = c.exec_command('docker exec jenkins bash /tmp/push11drv.sh', timeout=1200)
print(o.read().decode('utf-8', 'replace'))
c.close()
