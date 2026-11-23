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

tar_path = '_bundle2.tar.gz'
print('=== 重新打包（含最新修改）===')
with tarfile.open(tar_path, 'w:gz') as tar:
    for local, remote in files:
        p = os.path.join(ROOT, local)
        content = io.open(p, encoding='utf-8').read()
        # 确认关键内容已更新
        if remote == 'Dockerfile':
            ok = 'ARG RUNTIME_IMAGE' in content
            print(f'  Dockerfile  : {"OK 有 ARG RUNTIME_IMAGE" if ok else "!! 仍是旧版"}')
        if remote == 'start-nginx':
            has_t = 'nginx -t\n' in content and '强制校验' not in content
            print(f'  start-nginx : {"含 nginx -t 校验（旧）" if has_t else "OK 已去掉强制校验"}')
        info = tar.gettarinfo(p, arcname=remote)
        with open(p, 'rb') as f:
            tar.addfile(info, f)
        print(f'    打包 {local} -> {remote}')

print(f'\n包大小: {os.path.getsize(tar_path)} bytes')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

sftp = c.open_sftp()
sftp.put(tar_path, '/tmp/_bundle.tar.gz')
sftp.close()
print('已覆盖上传 155:/tmp/_bundle.tar.gz')

_, o, _ = c.exec_command('docker cp /tmp/_bundle.tar.gz jenkins:/tmp/_bundle.tar.gz && echo COPIED', timeout=120)
print(o.read().decode('utf-8', 'replace').strip())
c.close()
