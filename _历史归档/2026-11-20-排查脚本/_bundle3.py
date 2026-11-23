import io
import os
import sys
import tarfile
import paramiko

sys.stdout.reconfigure(encoding='utf-8')

ROOT = r'D:\AutoTestTools\Projects\jenkins自动化\定稿'

files = [
    ('app.Dockerfile',  'Dockerfile'),
    ('start-php-fpm',   'start-php-fpm'),
    ('start-nginx',     'start-nginx'),
    ('php-fpm.conf',    'php-fpm.conf'),
    ('nginx.conf',      'nginx.conf'),
    ('default.conf',    'default.conf'),
    ('.dockerignore',   '.dockerignore'),
]

tar_path = '_bundle3.tar.gz'
with tarfile.open(tar_path, 'w:gz') as tar:
    for local, remote in files:
        p = os.path.join(ROOT, local)
        info = tar.gettarinfo(p, arcname=remote)
        with open(p, 'rb') as f:
            tar.addfile(info, f)
print(f'打包完成: {os.path.getsize(tar_path)} bytes')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

sftp = c.open_sftp()
sftp.put(tar_path, '/tmp/_bundle.tar.gz')
sftp.close()
_, o, _ = c.exec_command('docker cp /tmp/_bundle.tar.gz jenkins:/tmp/_bundle.tar.gz && echo OK', timeout=120)
print(o.read().decode('utf-8', 'replace').strip())
c.close()
