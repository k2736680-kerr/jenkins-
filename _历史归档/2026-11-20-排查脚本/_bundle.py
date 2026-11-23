import io
import sys
import tarfile
import paramiko

sys.stdout.reconfigure(encoding='utf-8')

# 打包业务仓需要的文件：docker/8.2-fpm-r6/ 六个 + .dockerignore
ROOT = r'D:\AutoTestTools\Projects\jenkins自动化\定稿'

files = [
    ('app.Dockerfile',    'Dockerfile'),
    ('start-php-fpm',     'start-php-fpm'),
    ('start-nginx',       'start-nginx'),
    ('php-fpm.conf',      'php-fpm.conf'),
    ('nginx.conf',        'nginx.conf'),
    ('default.conf',      'default.conf'),
    ('.dockerignore',     '.dockerignore'),
]

tar_path = '_bundle.tar.gz'
with tarfile.open(tar_path, 'w:gz') as tar:
    for local, remote in files:
        p = f'{ROOT}\\{local}'
        info = tar.gettarinfo(p, arcname=remote)
        with open(p, 'rb') as f:
            tar.addfile(info, f)
        print(f'  打包 {local:18} -> {remote}')

import os
print(f'\n包大小: {os.path.getsize(tar_path)} bytes')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

sftp = c.open_sftp()
sftp.put(tar_path, '/tmp/_bundle.tar.gz')
sftp.close()
print('已上传 155:/tmp/_bundle.tar.gz')

# 拷进 jenkins 容器
_, o, _ = c.exec_command('docker cp /tmp/_bundle.tar.gz jenkins:/tmp/_bundle.tar.gz && echo COPIED', timeout=120)
print(o.read().decode('utf-8', 'replace').strip())

c.close()
