import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

diag = r'''#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/$(id -u)
export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock

STACK=/data/stacks/vega-server
VH=/data/volumes/vega-server

echo "########## 1. 待选表盘页面的 img 引用 ##########"
curl -s -m 10 -H "Host: 10.0.10.14:19999" \
  "http://127.0.0.1:19999/admin/faces?_selector%5Bface_type%5D=0" > /tmp/faces.html 2>/dev/null
echo "  页面大小: $(stat -c %s /tmp/faces.html 2>/dev/null) B"
echo "--- img src（前 10 个）---"
grep -oE '<img[^>]*src="[^"]*"' /tmp/faces.html 2>/dev/null | head -10
echo "--- 提取所有图片域名 ---"
grep -oE 'src="https?://[^/"]+' /tmp/faces.html 2>/dev/null | sort -u | head -10

echo
echo "########## 2. .env 里的存储配置 ##########"
grep -iE "qiniu|oss|s3|filesystem|storage|cdn|asset_url|FILESYSTEM" $STACK/.env 2>/dev/null || echo "  无相关配置"

echo
echo "########## 3. 容器内 storage/app 是否挂载 ##########"
docker exec vega-server-php sh -c '
  echo "--- storage/app ---"
  ls -la /var/www/html/storage/app/ 2>/dev/null | head -5
  echo "--- storage/app/public ---"
  ls /var/www/html/storage/app/public/ 2>/dev/null | head -8
  echo "--- public/storage 软链 ---"
  ls -l /var/www/html/public/storage 2>/dev/null
  echo "--- 磁盘占用 ---"
  du -sh /var/www/html/storage/app 2>/dev/null
'

echo
echo "########## 4. 宿主 volumes/app-uploads ##########"
ls -la $VH/app-uploads/ 2>/dev/null | head -8
du -sh $VH/app-uploads 2>/dev/null

echo
echo "########## 5. 数据库里的图片字段（看存的是什么格式）##########"
docker exec vega-server-php sh -c 'php -r "
\$e=file_get_contents(\"/var/www/html/.env\");
preg_match(\"/DB_HOST=(.*)/\",\$e,\$h); preg_match(\"/DB_DATABASE=(.*)/\",\$e,\$d);
preg_match(\"/DB_USERNAME=(.*)/\",\$e,\$u); preg_match(\"/DB_PASSWORD=(.*)/\",\$e,\$p);
\$h=trim(\$h[1]??\"\"); \$d=trim(\$d[1]??\"\"); \$u=trim(\$u[1]??\"\"); \$p=trim(\$p[1]??\"\");
echo \"db=\$u@\$h/\$d\n\";
try {
  \$pdo=new PDO(\"mysql:host=\$h;dbname=\$d\",\$u,\$p);
  \$r=\$pdo->query(\"SELECT id,name,image FROM faces LIMIT 5\")->fetchAll(PDO::FETCH_ASSOC);
  foreach(\$r as \$row) echo \"  id={\$row[\"id\"]} name={\$row[\"name\"]} image={\$row[\"image\"]}\n\";
} catch(Exception \$ex) { echo \"  DB err: \".substr(\$ex->getMessage(),0,120).\"\n\"; }
"' 2>&1 | head -12
'''

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

sftp = c.open_sftp()
with sftp.file('/tmp/dimg.sh', 'w') as f:
    f.write(diag)
sftp.close()
c.exec_command('docker cp /tmp/dimg.sh jenkins:/tmp/dimg.sh', timeout=60)[1].read()

drv = '''#!/bin/bash
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  /tmp/dimg.sh deploy@10.0.10.14:/tmp/dimg.sh
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  deploy@10.0.10.14 "bash /tmp/dimg.sh"
'''
sftp = c.open_sftp()
with sftp.file('/tmp/dimgdrv.sh', 'w') as f:
    f.write(drv)
sftp.close()
c.exec_command('docker cp /tmp/dimgdrv.sh jenkins:/tmp/dimgdrv.sh', timeout=60)[1].read()

_, o, e = c.exec_command('docker exec jenkins bash /tmp/dimgdrv.sh', timeout=400)
print(o.read().decode('utf-8', 'replace'))
er = e.read().decode('utf-8', 'replace')
if er.strip() and 'Authorized' not in er:
    print('STDERR:', er[:400])
c.close()
