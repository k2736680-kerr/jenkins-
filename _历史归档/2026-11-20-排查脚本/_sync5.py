import io
import os
import sys
import tarfile
import paramiko

sys.stdout.reconfigure(encoding='utf-8')

ROOT = r'D:\AutoTestTools\Projects\jenkins自动化\定稿'
files = [
    ('app.Dockerfile', 'Dockerfile'),
    ('start-php-fpm',  'start-php-fpm'),
    ('start-nginx',    'start-nginx'),
    ('php-fpm.conf',   'php-fpm.conf'),
    ('nginx.conf',     'nginx.conf'),
    ('default.conf',   'default.conf'),
    ('.dockerignore',  '.dockerignore'),
]

tar_path = '_bundle5.tar.gz'
with tarfile.open(tar_path, 'w:gz') as tar:
    for local, remote in files:
        p = os.path.join(ROOT, local)
        info = tar.gettarinfo(p, arcname=remote)
        with open(p, 'rb') as f:
            tar.addfile(info, f)

d = io.open(os.path.join(ROOT, 'app.Dockerfile'), encoding='utf-8').read()
print('Dockerfile 校验:')
print('  ignore-platform-req=php :', d.count('--ignore-platform-req=php'), '处')
print('  COPY docker/8.2-fpm/    :', d.count('COPY docker/8.2-fpm/'), '处')
print('  残留 docker/8.2/        :', d.count('COPY docker/8.2/'), '处')

print(f'\n包大小: {os.path.getsize(tar_path)} bytes')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

sftp = c.open_sftp()
sftp.put(tar_path, '/tmp/_bundle.tar.gz')
sftp.close()

# 强同步到正式服
cmd = (
    'docker exec jenkins rm -f /tmp/_bundle.tar.gz; '
    'docker cp /tmp/_bundle.tar.gz jenkins:/tmp/_bundle.tar.gz'
)
c.exec_command(cmd, timeout=120)[1].read()

drv = '''#!/bin/bash
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  deploy@10.0.10.14 "rm -f /tmp/_bundle.tar.gz"
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  /tmp/_bundle.tar.gz deploy@10.0.10.14:/tmp/_bundle.tar.gz
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  deploy@10.0.10.14 "md5sum /tmp/_bundle.tar.gz; tar xzOf /tmp/_bundle.tar.gz Dockerfile | grep -c 'COPY docker/8.2-fpm'"
'''
sftp = c.open_sftp()
with sftp.file('/tmp/sync5.sh', 'w') as f:
    f.write(drv)
sftp.close()
c.exec_command('docker cp /tmp/sync5.sh jenkins:/tmp/sync5.sh', timeout=60)[1].read()

_, o, _ = c.exec_command('docker exec jenkins bash /tmp/sync5.sh', timeout=180)
print()
print('正式服同步结果:')
print(o.read().decode('utf-8', 'replace'))
c.close()
