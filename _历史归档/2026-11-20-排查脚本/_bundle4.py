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

tar_path = '_bundle4.tar.gz'
with tarfile.open(tar_path, 'w:gz') as tar:
    for local, remote in files:
        p = os.path.join(ROOT, local)
        info = tar.gettarinfo(p, arcname=remote)
        with open(p, 'rb') as f:
            tar.addfile(info, f)
        if remote == 'Dockerfile':
            c = io.open(p, encoding='utf-8').read()
            print('Dockerfile 含 ignore-platform-req=php:', '--ignore-platform-req=php' in c)

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

sftp = c.open_sftp()
sftp.put(tar_path, '/tmp/_bundle.tar.gz')
sftp.close()

# 同时更新 155 业务仓里的 Dockerfile（保持同步）
_, o, _ = c.exec_command(
    'mkdir -p /home/kerr/vega-build/docker/8.2-fpm && '
    'cd /home/kerr/vega-build/docker/8.2-fpm && tar xzf /tmp/_bundle.tar.gz && '
    'mv Dockerfile Dockerfile 2>/dev/null; ls -la', timeout=60)
print(o.read().decode('utf-8', 'replace'))

c.exec_command('docker cp /tmp/_bundle.tar.gz jenkins:/tmp/_bundle.tar.gz', timeout=120)[1].read()
print('已上传')
c.close()
