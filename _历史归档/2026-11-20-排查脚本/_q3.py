import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

script = r'''#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/$(id -u)
export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock

echo "############ 对比：新容器 vs 现网（宝塔）的 FaceController ############"

echo
echo "=== 1. FaceController 里 image() 相关行 ==="
echo "--- 新容器（镜像内）---"
docker exec vega-server-php grep -n "image(" /var/www/html/app/Admin/Controllers/FaceController.php 2>/dev/null | head -10

echo "--- 现网（宝塔目录）---"
docker run --rm -v /www/wwwroot/vega-server:/app:ro alpine sh -c \
  'grep -n "image(" /app/app/Admin/Controllers/FaceController.php 2>/dev/null | head -10' 2>&1

echo
echo "=== 2. 两边文件大小/md5 对比 ==="
echo "--- 新容器 ---"
docker exec vega-server-php sh -c 'md5sum /var/www/html/app/Admin/Controllers/FaceController.php; stat -c "%s" /var/www/html/app/Admin/Controllers/FaceController.php'
echo "--- 现网 ---"
docker run --rm -v /www/wwwroot/vega-server:/app:ro alpine sh -c \
  'md5sum /app/app/Admin/Controllers/FaceController.php; stat -c "%s" /app/app/Admin/Controllers/FaceController.php' 2>&1

echo
echo "=== 3. 关键：dcat-admin 的 image() 方法怎么处理 prefix ==="
docker exec vega-server-php sh -c 'grep -rn "function image" /var/www/html/vendor/dcat/laravel-admin/src/Grid/Displayers/*.php /var/www/html/vendor/dcat/laravel-admin/src/Grid/*.php 2>/dev/null | head -5'

echo
echo "=== 4. 现网 .env 的 ALI_CDN / JENKINS_DISK（用 docker 读）==="
docker run --rm -v /www/wwwroot/vega-server/.env:/e:ro alpine sh -c 'grep -iE "ALI_CDN|JENKINS_DISK|FILESYSTEM|APP_URL" /e' 2>&1 | head -10
'''

sftp = c.open_sftp()
with sftp.file('/tmp/q3.sh', 'w') as f:
    f.write(script)
sftp.close()
c.exec_command('docker cp /tmp/q3.sh jenkins:/tmp/q3.sh', timeout=60)[1].read()

drv = '''#!/bin/bash
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  /tmp/q3.sh deploy@10.0.10.14:/tmp/q3.sh
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  deploy@10.0.10.14 "bash /tmp/q3.sh"
'''
sftp = c.open_sftp()
with sftp.file('/tmp/q3drv.sh', 'w') as f:
    f.write(drv)
sftp.close()
c.exec_command('docker cp /tmp/q3drv.sh jenkins:/tmp/q3drv.sh', timeout=60)[1].read()

_, o, _ = c.exec_command('docker exec jenkins bash /tmp/q3drv.sh', timeout=400)
print(o.read().decode('utf-8', 'replace')[:5000])
c.close()
