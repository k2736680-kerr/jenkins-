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

tar_path = '_bundle6.tar.gz'
with tarfile.open(tar_path, 'w:gz') as tar:
    for local, remote in files:
        p = os.path.join(ROOT, local)
        info = tar.gettarinfo(p, arcname=remote)
        with open(p, 'rb') as f:
            tar.addfile(info, f)

d = io.open(os.path.join(ROOT, 'default.conf'), encoding='utf-8').read()
print('default.conf 校验:')
print('  HTTP_HOST 参数  :', 'fastcgi_param HTTP_HOST' in d)
print('  SERVER_PORT 参数:', 'fastcgi_param SERVER_PORT' in d)

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

sftp = c.open_sftp()
sftp.put(tar_path, '/tmp/_bundle.tar.gz')
sftp.close()

c.exec_command('docker exec jenkins rm -f /tmp/_bundle.tar.gz; docker cp /tmp/_bundle.tar.gz jenkins:/tmp/_bundle.tar.gz', timeout=120)[1].read()

drv = '''#!/bin/bash
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  deploy@10.0.10.14 "rm -f /tmp/_bundle.tar.gz"
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  /tmp/_bundle.tar.gz deploy@10.0.10.14:/tmp/_bundle.tar.gz
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  deploy@10.0.10.14 "tar xzOf /tmp/_bundle.tar.gz default.conf | grep -c 'HTTP_HOST'"
'''
sftp = c.open_sftp()
with sftp.file('/tmp/s6.sh', 'w') as f:
    f.write(drv)
sftp.close()
c.exec_command('docker cp /tmp/s6.sh jenkins:/tmp/s6.sh', timeout=60)[1].read()

_, o, _ = c.exec_command('docker exec jenkins bash /tmp/s6.sh', timeout=180)
print('\n正式服同步（HTTP_HOST 计数）:', o.read().decode('utf-8', 'replace').strip())
c.close()
