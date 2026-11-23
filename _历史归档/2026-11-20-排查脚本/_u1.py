import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

script = r'''#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/$(id -u)
export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock

echo "############ 1. 代码里所有 uploads 路径引用 ############"
docker exec vega-server-php sh -c '
grep -rn "uploads" /var/www/html/app /var/www/html/config /var/www/html/routes 2>/dev/null \
  | grep -v "\.git" | head -30
'

echo
echo "############ 2. public_path 用法 ############"
docker exec vega-server-php sh -c '
grep -rn "public_path" /var/www/html/app 2>/dev/null | head -20
'

echo
echo "############ 3. vega-project 这个目录是谁建的 ############"
docker exec vega-server-php sh -c '
grep -rn "vega-project" /var/www/html/app 2>/dev/null | head -10
'
'''

sftp = c.open_sftp()
with sftp.file('/tmp/u1.sh', 'w') as f:
    f.write(script)
sftp.close()
c.exec_command('docker cp /tmp/u1.sh jenkins:/tmp/u1.sh', timeout=60)[1].read()

drv = '''#!/bin/bash
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  /tmp/u1.sh deploy@10.0.10.14:/tmp/u1.sh
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  deploy@10.0.10.14 "bash /tmp/u1.sh"
'''
sftp = c.open_sftp()
with sftp.file('/tmp/u1drv.sh', 'w') as f:
    f.write(drv)
sftp.close()
c.exec_command('docker cp /tmp/u1drv.sh jenkins:/tmp/u1drv.sh', timeout=60)[1].read()

_, o, _ = c.exec_command('docker exec jenkins bash /tmp/u1drv.sh', timeout=300)
print(o.read().decode('utf-8', 'replace')[:6000])
c.close()
