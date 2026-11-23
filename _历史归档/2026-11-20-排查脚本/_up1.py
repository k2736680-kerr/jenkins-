import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

script = r'''#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/$(id -u)
export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock

echo "############ 1. 现网上传文件在哪 ############"
echo "--- /www/wwwroot/vega-server/public/uploads ---"
ls -ld /www/wwwroot/vega-server/public/uploads 2>/dev/null && du -sh /www/wwwroot/vega-server/public/uploads 2>/dev/null
echo "--- 有没有 vega-project 子目录 ---"
ls /www/wwwroot/vega-server/public/uploads/vega-project/ 2>/dev/null | head -5
echo "--- 找那个具体文件 ---"
find /www/wwwroot/vega-server -path "*451/2026-11-16*" -name "*.png" 2>/dev/null | head -3

echo
echo "############ 2. 新容器里有没有 ############"
docker exec vega-server-php sh -c '
  echo "--- public/uploads ---"
  ls -ld /var/www/html/public/uploads 2>&1
  echo "--- 内容 ---"
  ls /var/www/html/public/uploads/ 2>/dev/null | head -5
  echo "--- 那个文件 ---"
  ls -l /var/www/html/public/uploads/vega-project/451/ 2>/dev/null | head -3
'

echo
echo "############ 3. 现网 uploads 的真实位置（可能是软链）############"
ls -ld /www/wwwroot/vega-server/public/uploads 2>/dev/null
readlink -f /www/wwwroot/vega-server/public/uploads 2>/dev/null
echo "--- storage 里有没有 ---"
ls -ld /www/wwwroot/vega-server/storage/app/public/uploads 2>/dev/null

echo
echo "############ 4. 宝塔 nginx 怎么配的 /uploads ############"
grep -rn "uploads" /www/server/panel/vhost/nginx/*.conf 2>/dev/null | head -5 || echo "  读不到 nginx 配置（需 root）"

echo
echo "############ 5. 现网磁盘占用对比 ############"
du -sh /www/wwwroot/vega-server/public/uploads 2>/dev/null
du -sh /www/wwwroot/vega-server/storage 2>/dev/null
'''

sftp = c.open_sftp()
with sftp.file('/tmp/up1.sh', 'w') as f:
    f.write(script)
sftp.close()
c.exec_command('docker cp /tmp/up1.sh jenkins:/tmp/up1.sh', timeout=60)[1].read()

drv = '''#!/bin/bash
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  /tmp/up1.sh deploy@10.0.10.14:/tmp/up1.sh
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  deploy@10.0.10.14 "bash /tmp/up1.sh"
'''
sftp = c.open_sftp()
with sftp.file('/tmp/up1drv.sh', 'w') as f:
    f.write(drv)
sftp.close()
c.exec_command('docker cp /tmp/up1drv.sh jenkins:/tmp/up1drv.sh', timeout=60)[1].read()

_, o, _ = c.exec_command('docker exec jenkins bash /tmp/up1drv.sh', timeout=300)
print(o.read().decode('utf-8', 'replace')[:4000])
c.close()
