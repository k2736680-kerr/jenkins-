import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

REG = 'moyoung-ap-southeast-1.cr.volces.com'
IMG = f'{REG}/service/php-runtime:8.2-fpm-arm64'

# 脚本内容：在正式服上后台拉取
script = f'''#!/bin/bash
# 在正式服上后台拉基础镜像（脱离会话）
export XDG_RUNTIME_DIR=/run/user/$(id -u)
export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock

echo "start $(date '+%F %T')"
docker pull --platform linux/arm64 {IMG}
rc=$?
echo "rc=$rc end $(date '+%F %T')"
docker images | grep php-runtime
'''

# 1. 从本地连 155
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

sftp = c.open_sftp()
with sftp.file('/tmp/pull-base.sh', 'w') as f:
    f.write(script)
sftp.close()
print('已写到 155:/tmp/pull-base.sh')

# 2. docker cp 进 jenkins 容器
_, out, _ = c.exec_command('docker cp /tmp/pull-base.sh jenkins:/tmp/pull-base.sh && echo COPIED', timeout=60)
print(out.read().decode('utf-8', 'replace'))

# 3. 从 jenkins 容器 scp 到正式服并后台执行
remote = (
    "scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes "
    "/tmp/pull-base.sh deploy@10.0.10.14:/tmp/pull-base.sh && "
    "ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes "
    "deploy@10.0.10.14 'chmod +x /tmp/pull-base.sh && "
    "nohup setsid /tmp/pull-base.sh > /tmp/pull.log 2>&1 < /dev/null & echo STARTED_PID=$!'"
)

_, out, err = c.exec_command(f'docker exec jenkins bash -c "{remote}"', timeout=120)
print(out.read().decode('utf-8', 'replace'))
e = err.read().decode('utf-8', 'replace')
if e.strip():
    print('STDERR:', e[:400])
c.close()