import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

script = r'''#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/$(id -u)
export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock

echo "=== 1. qiniu disk 配置 ==="
docker exec vega-server-php sed -n '55,95p' /var/www/html/config/filesystems.php

echo
echo "=== 2. .env 里 qiniu 变量 ==="
grep -iE "qiniu|QN_|ACCESS|SECRET|BUCKET" /data/stacks/vega-server/.env || echo "  无"

echo
echo "=== 3. tinker 测 URL 生成 ==="
docker exec vega-server-php sh -c 'cd /var/www/html && php artisan tinker --execute="echo Storage::disk(\"qiniu\")->url(\"images/test.png\");" ' 2>&1 | tail -3

echo
echo "=== 4. AppServiceProvider 的 disk 注入 ==="
docker exec vega-server-php sed -n '50,85p' /var/www/html/app/Providers/AppServiceProvider.php
'''

sftp = c.open_sftp()
with sftp.file('/tmp/q1.sh', 'w') as f:
    f.write(script)
sftp.close()
c.exec_command('docker cp /tmp/q1.sh jenkins:/tmp/q1.sh', timeout=60)[1].read()

drv = '''#!/bin/bash
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  /tmp/q1.sh deploy@10.0.10.14:/tmp/q1.sh
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  deploy@10.0.10.14 "bash /tmp/q1.sh"
'''
sftp = c.open_sftp()
with sftp.file('/tmp/q1drv.sh', 'w') as f:
    f.write(drv)
sftp.close()
c.exec_command('docker cp /tmp/q1drv.sh jenkins:/tmp/q1drv.sh', timeout=60)[1].read()

_, o, e = c.exec_command('docker exec jenkins bash /tmp/q1drv.sh', timeout=300)
out = o.read().decode('utf-8', 'replace')
print(out[:6000])
c.close()
