import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

diag = r'''#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/$(id -u)
export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock

echo "########## 1. 直接测 CDN 图片是否可访问 ##########"
for p in "images/97c06a701d0be64ef3f9fb8f325d57d1.png" \\
         "face-preview/08b3f46211707b3c0ce1226ccb960a59.png" \\
         "face-preview-hd/e884cd0afd96b5accc855b2cbacc133a.png"; do
  url="https://qn-hscdn2.moyoung.com/$p"
  echo "--- $url ---"
  curl -s -m 10 -o /dev/null -w "  宿主机: http=%{http_code} size=%{size_download} type=%{content_type}\n" "$url" 2>&1
  docker exec vega-server-php sh -c "curl -s -m 10 -o /dev/null -w '  容器内: http=%{http_code} size=%{size_download}\n' '$url'" 2>&1
done

echo
echo "########## 2. filesystems.php 里 qiniu disk 的完整配置 ##########"
docker exec vega-server-php sh -c 'sed -n "55,100p" /var/www/html/config/filesystems.php' 2>&1

echo
echo "########## 3. .env 里 qiniu 相关（是否缺 key）##########"
grep -iE "qiniu|QN_|ACCESS_KEY|SECRET_KEY|BUCKET" /data/stacks/vega-server/.env 2>/dev/null || echo "  ⚠️ 没有 qiniu 相关配置"

echo
echo "########## 4. AppServiceProvider 里的 qiniu 配置注入 ##########"
docker exec vega-server-php sh -c 'sed -n "55,90p" /var/www/html/app/Providers/AppServiceProvider.php' 2>&1

echo
echo "########## 5. 通过 artisan tinker 测 Storage::disk(qiniu)->url() ##########"
docker exec vega-server-php sh -c 'cd /var/www/html && php artisan tinker --execute="echo Storage::disk(\"qiniu\")->url(\"images/97c06a701d0be64ef3f9fb8f325d57d1.png\");" 2>&1 | tail -5'
'''

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

sftp = c.open_sftp()
with sftp.file('/tmp/dqn.sh', 'w') as f:
    f.write(diag)
sftp.close()
c.exec_command('docker cp /tmp/dqn.sh jenkins:/tmp/dqn.sh', timeout=60)[1].read()

drv = '''#!/bin/bash
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  /tmp/dqn.sh deploy@10.0.10.14:/tmp/dqn.sh
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  deploy@10.0.10.14 "bash /tmp/dqn.sh"
'''
sftp = c.open_sftp()
with sftp.file('/tmp/dqndrv.sh', 'w') as f:
    f.write(drv)
sftp.close()
c.exec_command('docker cp /tmp/dqndrv.sh jenkins:/tmp/dqndrv.sh', timeout=60)[1].read()

_, o, e = c.exec_command('docker exec jenkins bash /tmp/dqndrv.sh', timeout=400)
print(o.read().decode('utf-8', 'replace'))
er = e.read().decode('utf-8', 'replace')
if er.strip() and 'Authorized' not in er:
    print('STDERR:', er[:300])
c.close()
