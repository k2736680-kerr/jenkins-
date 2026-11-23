import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

# 1. 确认 155 上的包
_, o, _ = c.exec_command('ls -la /tmp/_bundle.tar.gz && md5sum /tmp/_bundle.tar.gz', timeout=30)
print('155 上的包:')
print(o.read().decode('utf-8', 'replace'))

# 2. 强删容器内的旧包再拷
cmd = (
    'docker exec jenkins rm -f /tmp/_bundle.tar.gz; '
    'docker cp /tmp/_bundle.tar.gz jenkins:/tmp/_bundle.tar.gz && '
    'docker exec jenkins md5sum /tmp/_bundle.tar.gz'
)
_, o, e = c.exec_command(cmd, timeout=120)
print('容器内的包:')
print(o.read().decode('utf-8', 'replace'))
er = e.read().decode('utf-8', 'replace')
if er.strip():
    print('ERR:', er[:200])

# 3. 强删正式服上的旧包再传
drv = '''#!/bin/bash
set -x
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  deploy@10.0.10.14 "rm -f /tmp/_bundle.tar.gz"
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  /tmp/_bundle.tar.gz deploy@10.0.10.14:/tmp/_bundle.tar.gz
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  deploy@10.0.10.14 "md5sum /tmp/_bundle.tar.gz; ls -la /tmp/_bundle.tar.gz; grep -c ignore-platform-req=php <(tar xzOf /tmp/_bundle.tar.gz Dockerfile)"
'''
sftp = c.open_sftp()
with sftp.file('/tmp/force-scp.sh', 'w') as f:
    f.write(drv)
sftp.close()
c.exec_command('docker cp /tmp/force-scp.sh jenkins:/tmp/force-scp.sh', timeout=60)[1].read()

_, o, e = c.exec_command('docker exec jenkins bash /tmp/force-scp.sh', timeout=200)
print('\n正式服上的包:')
print(o.read().decode('utf-8', 'replace'))
er = e.read().decode('utf-8', 'replace')
if er.strip() and 'Authorized' not in er:
    print('STDERR:', er[:400])
c.close()
