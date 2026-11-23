import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

script = r'''#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/$(id -u)
export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock

echo "=== 找「待选表盘列表」对应的路由 ==="
docker exec vega-server-php sh -c 'php /var/www/html/artisan route:list 2>/dev/null | grep -iE "select-face|待选|face-tpl" | head -10'

echo
echo "=== 看控制器里怎么生成图片 URL ==="
docker exec vega-server-php sh -c 'grep -rn "preview" /var/www/html/app/Admin/Controllers/FaceController.php 2>/dev/null | head -15'

echo
echo "=== 找 FaceController 或列表控制器 ==="
docker exec vega-server-php sh -c 'ls /var/www/html/app/Admin/Controllers/ | grep -iE "face" | head -10'
'''

sftp = c.open_sftp()
with sftp.file('/tmp/q2.sh', 'w') as f:
    f.write(script)
sftp.close()
c.exec_command('docker cp /tmp/q2.sh jenkins:/tmp/q2.sh', timeout=60)[1].read()

drv = '''#!/bin/bash
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  /tmp/q2.sh deploy@10.0.10.14:/tmp/q2.sh
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  deploy@10.0.10.14 "bash /tmp/q2.sh"
'''
sftp = c.open_sftp()
with sftp.file('/tmp/q2drv.sh', 'w') as f:
    f.write(drv)
sftp.close()
c.exec_command('docker cp /tmp/q2drv.sh jenkins:/tmp/q2drv.sh', timeout=60)[1].read()

_, o, _ = c.exec_command('docker exec jenkins bash /tmp/q2drv.sh', timeout=300)
print(o.read().decode('utf-8', 'replace')[:4000])
c.close()
