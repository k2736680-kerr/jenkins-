import sys, paramiko, io

sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

sftp = c.open_sftp()
BASE = '/home/kerr/vega-build/docker/8.2-fpm-r6'

# 建目录
try:
    sftp.mkdir(BASE)
except Exception:
    pass

files = {
    'app.Dockerfile':   r'定稿\app.Dockerfile',
    'start-php-fpm':    r'定稿\start-php-fpm',
    'start-nginx':      r'定稿\start-nginx',
    'php-fpm.conf':     r'定稿\php-fpm.conf',
    'nginx.conf':       r'定稿\nginx.conf',
    'default.conf':     r'定稿\default.conf',
}

for remote, local in files.items():
    content = io.open(local, encoding='utf-8').read()
    path = f'{BASE}/{remote}'
    with sftp.file(path, 'w') as f:
        f.write(content)
    print(f'put {path}  ({len(content)} bytes)')

# .dockerignore 放仓根（先备份现有的）
sftp.close()

# 改名 Dockerfile
_, out, _ = c.exec_command(f'cd {BASE} && mv app.Dockerfile Dockerfile && chmod 755 start-php-fpm start-nginx && ls -la', timeout=60)
print()
print(out.read().decode('utf-8', 'replace'))
c.close()