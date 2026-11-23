import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

test = '''#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/$(id -u)
export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock

echo "########## 1. 正式服本身的位置 ##########"
echo "--- 内网 IP ---"
ip -4 addr show 2>/dev/null | grep 'inet ' | grep -v '127.0.0.1' | head -3
echo "--- 默认网关 ---"
ip route | grep default | head -1
echo "--- 公网出口（判断在哪个区域）---"
curl -s -m 8 https://myip.ipip.net 2>/dev/null || curl -s -m 8 http://ip-api.com/json 2>/dev/null | head -c 300 || echo "无法查询"

echo
echo "########## 2. 到内网 155 的速度（基线） ##########"
timeout 15 curl -s -o /dev/null -w "  155: time=%{time_total}s\\n" http://10.0.30.155:39322/ 2>&1

echo
echo "########## 3. 到国内服务（阿里云镜像站）速度 ##########"
curl -s -m 20 -r 0-5242879 -o /dev/null \
  -w "  阿里云 5MB: speed=%{speed_download}B/s time=%{time_total}s\\n" \
  https://mirrors.aliyun.com/debian/dists/trixie/main/binary-arm64/Packages.xz 2>&1

echo
echo "########## 4. 到火山北京仓库（国内 region）##########"
curl -s -m 15 -o /dev/null -w "  cn-beijing: http=%{http_code} time=%{time_total}s\\n" \
  https://moyoung-cn-beijing.cr.volces.com/v2/ 2>&1

echo
echo "########## 5. 到火山新加坡仓库（当前在拉的）##########"
curl -s -m 15 -o /dev/null -w "  ap-southeast-1: http=%{http_code} time=%{time_total}s\\n" \
  https://moyoung-ap-southeast-1.cr.volces.com/v2/ 2>&1

echo
echo "########## 6. 当前拉取进度 ##########"
D=/home/deploy/.local/share/docker
echo "  已下载: $(( $(du -sk $D 2>/dev/null | cut -f1) / 1024 )) MB / 468 MB"
pgrep -c -f "docker pull" > /dev/null && echo "  仍在拉取" || echo "  已结束"
'''

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

sftp = c.open_sftp()
with sftp.file('/tmp/nettest.sh', 'w') as f:
    f.write(test)
sftp.close()
c.exec_command('docker cp /tmp/nettest.sh jenkins:/tmp/nettest.sh', timeout=60)[1].read()

drv = '''#!/bin/bash
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  /tmp/nettest.sh deploy@10.0.10.14:/tmp/nettest.sh
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  deploy@10.0.10.14 "bash /tmp/nettest.sh"
'''
sftp = c.open_sftp()
with sftp.file('/tmp/nettestdrv.sh', 'w') as f:
    f.write(drv)
sftp.close()
c.exec_command('docker cp /tmp/nettestdrv.sh jenkins:/tmp/nettestdrv.sh', timeout=60)[1].read()

_, o, e = c.exec_command('docker exec jenkins bash /tmp/nettestdrv.sh', timeout=200)
print(o.read().decode('utf-8', 'replace'))
er = e.read().decode('utf-8', 'replace')
if er.strip() and 'Authorized' not in er:
    print('STDERR:', er[:300])
c.close()
