import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

diag = r'''#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/$(id -u)
export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock

echo "########## 1. 页面 HTML 里的资源引用 ##########"
curl -s -m 8 http://127.0.0.1:19999/admin/auth/login > /tmp/page.html
echo "--- CSS/JS 引用 ---"
grep -oE '(href|src)="[^"]*\.(css|js)[^"]*"' /tmp/page.html | head -10
echo
echo "--- HTML 前 30 行 ---"
head -30 /tmp/page.html

echo
echo "########## 2. 实际请求一个静态资源 ##########"
CSS=$(grep -oE 'href="[^"]*\.css[^"]*"' /tmp/page.html | head -1 | sed 's/href="//;s/"//')
echo "  测试资源: $CSS"
if [ -n "$CSS" ]; then
  echo "  --- 完整 URL ---"
  echo "  $CSS"
  PATH_ONLY=$(echo "$CSS" | sed 's|^https\?://[^/]*||')
  echo "  --- 请求路径: $PATH_ONLY ---"
  curl -s -m 5 -o /dev/null -w "  本地: http=%{http_code} size=%{size_download} type=%{content_type}\n" "http://127.0.0.1:19999$PATH_ONLY" 2>&1
  curl -s -m 5 -D - -o /dev/null "http://127.0.0.1:19999$PATH_ONLY" 2>&1 | head -6
fi

echo
echo "########## 3. 直接试已知路径 ##########"
for p in /assets/index.2dc3d53a.js /css/app.css /vendor/dcat-admin/adminlte/adminlte.css /favicon.ico; do
  code=$(curl -s -m 5 -o /dev/null -w '%{http_code}' "http://127.0.0.1:19999$p")
  echo "  $p -> $code"
done

echo
echo "########## 4. 容器内 public 目录 ##########"
docker exec vega-server-php sh -c 'ls /var/www/html/public/ | head -10; echo "---assets---"; ls /var/www/html/public/assets/ 2>/dev/null | head -5'

echo
echo "########## 5. .env 里的 URL 相关 ##########"
grep -E "APP_URL|ASSET_URL|APP_ENV|APP_DEBUG|HTTPS|SESSION_DOMAIN|FORCE_HTTPS" /data/stacks/vega-server/.env

echo
echo "########## 6. nginx 错误日志 ##########"
tail -20 /data/logs/vega-server/nginx/error.log 2>/dev/null || docker logs vega-server-nginx 2>&1 | tail -10
'''

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

sftp = c.open_sftp()
with sftp.file('/tmp/diag.sh', 'w') as f:
    f.write(diag)
sftp.close()
c.exec_command('docker cp /tmp/diag.sh jenkins:/tmp/diag.sh', timeout=60)[1].read()

drv = '''#!/bin/bash
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  /tmp/diag.sh deploy@10.0.10.14:/tmp/diag.sh
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  deploy@10.0.10.14 "bash /tmp/diag.sh"
'''
sftp = c.open_sftp()
with sftp.file('/tmp/diagdrv.sh', 'w') as f:
    f.write(drv)
sftp.close()
c.exec_command('docker cp /tmp/diagdrv.sh jenkins:/tmp/diagdrv.sh', timeout=60)[1].read()

_, o, e = c.exec_command('docker exec jenkins bash /tmp/diagdrv.sh', timeout=400)
print(o.read().decode('utf-8', 'replace'))
er = e.read().decode('utf-8', 'replace')
if er.strip() and 'Authorized' not in er:
    print('STDERR:', er[:400])
c.close()
