import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

REG = 'moyoung-ap-southeast-1.cr.volces.com'
IMG = f'{REG}/service/php-runtime:8.2-fpm-arm64'

# 在正式服本地执行的脚本（单引号安全，无嵌套）
pull_script = f'''#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/$(id -u)
export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock
LOG=/tmp/pull.log
echo "=== start $(date '+%F %T') ===" > $LOG
docker pull --platform linux/arm64 {IMG} >> $LOG 2>&1
echo "=== rc=$? end $(date '+%F %T') ===" >> $LOG
docker images | grep php-runtime >> $LOG 2>&1
'''

# 在 jenkins 容器里执行的脚本（负责 scp + ssh 到正式服）
jenkins_script = '''#!/bin/bash
set -x
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  /tmp/pull-base.sh deploy@10.0.10.14:/tmp/pull-base.sh
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  deploy@10.0.10.14 "chmod +x /tmp/pull-base.sh; nohup /tmp/pull-base.sh > /dev/null 2>&1 & echo STARTED"
'''

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

sftp = c.open_sftp()
with sftp.file('/tmp/pull-base.sh', 'w') as f:
    f.write(pull_script)
with sftp.file('/tmp/jenkins-driver.sh', 'w') as f:
    f.write(jenkins_script)
sftp.close()
print('两个脚本已写到 155:/tmp/')

# 拷进 jenkins 容器
for f in ['pull-base.sh', 'jenkins-driver.sh']:
    _, o, _ = c.exec_command(f'docker cp /tmp/{f} jenkins:/tmp/{f} && echo "copied {f}"', timeout=60)
    print(o.read().decode('utf-8', 'replace').strip())

# 执行
_, o, e = c.exec_command('docker exec jenkins bash /tmp/jenkins-driver.sh', timeout=180)
print('=== driver 输出 ===')
print(o.read().decode('utf-8', 'replace'))
er = e.read().decode('utf-8', 'replace')
if er.strip():
    print('STDERR:', er[:600])
c.close()