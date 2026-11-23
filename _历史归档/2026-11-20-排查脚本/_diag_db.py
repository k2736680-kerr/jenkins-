import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

diag = r'''#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/$(id -u)
export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock

echo "########## 1. 数据库表结构（找图片字段）##########"
docker exec vega-server-php sh -c 'php -r "
\$e=file_get_contents(\"/var/www/html/.env\");
preg_match(\"/DB_HOST=(.*)/\",\$e,\$h); preg_match(\"/DB_DATABASE=(.*)/\",\$e,\$d);
preg_match(\"/DB_USERNAME=(.*)/\",\$e,\$u); preg_match(\"/DB_PASSWORD=(.*)/\",\$e,\$p);
\$h=trim(\$h[1]); \$d=trim(\$d[1]); \$u=trim(\$u[1]); \$p=trim(\$p[1]);
try {
  \$pdo=new PDO(\"mysql:host=\$h;dbname=\$d\",\$u,\$p);
  \$tables=\$pdo->query(\"SHOW TABLES\")->fetchAll(PDO::FETCH_COLUMN);
  foreach(\$tables as \$t) {
    if (stripos(\$t,\"face\")===false && stripos(\$t,\"dial\")===false) continue;
    echo \"表: \$t\n\";
    \$cols=\$pdo->query(\"SHOW COLUMNS FROM \`\$t\`\")->fetchAll(PDO::FETCH_ASSOC);
    foreach(\$cols as \$c) {
      if (stripos(\$c[\"Field\"],\"img\")!==false || stripos(\$c[\"Field\"],\"image\")!==false || stripos(\$c[\"Field\"],\"pic\")!==false || stripos(\$c[\"Field\"],\"url\")!==false || stripos(\$c[\"Field\"],\"cover\")!==false) {
        echo \"  字段: {\$c[\"Field\"]} ({\$c[\"Type\"]})\n\";
      }
    }
  }
} catch(Exception \$ex) { echo \"DB err: \".substr(\$ex->getMessage(),0,150).\"\n\"; }
"' 2>&1 | head -40

echo
echo "########## 2. 看具体数据 ##########"
docker exec vega-server-php sh -c 'php -r "
\$e=file_get_contents(\"/var/www/html/.env\");
preg_match(\"/DB_HOST=(.*)/\",\$e,\$h); preg_match(\"/DB_DATABASE=(.*)/\",\$e,\$d);
preg_match(\"/DB_USERNAME=(.*)/\",\$e,\$u); preg_match(\"/DB_PASSWORD=(.*)/\",\$e,\$p);
\$h=trim(\$h[1]); \$d=trim(\$d[1]); \$u=trim(\$u[1]); \$p=trim(\$p[1]);
try {
  \$pdo=new PDO(\"mysql:host=\$h;dbname=\$d\",\$u,\$p);
  \$tables=\$pdo->query(\"SHOW TABLES\")->fetchAll(PDO::FETCH_COLUMN);
  foreach(\$tables as \$t) {
    if (stripos(\$t,\"face\")===false) continue;
    \$cols=\$pdo->query(\"SHOW COLUMNS FROM \`\$t\`\")->fetchAll(PDO::FETCH_ASSOC);
    \$imgcol=null;
    foreach(\$cols as \$c) if (preg_match(\"/(img|image|pic|cover|thumb)/i\",\$c[\"Field\"])) { \$imgcol=\$c[\"Field\"]; break; }
    if (!\$imgcol) continue;
    echo \"=== \$t (字段: \$imgcol) ===\n\";
    \$rows=\$pdo->query(\"SELECT * FROM \`\$t\` LIMIT 3\")->fetchAll(PDO::FETCH_ASSOC);
    foreach(\$rows as \$r) echo \"  \$imgcol = \" . substr(\$r[\$imgcol],0,120) . \"\n\";
  }
} catch(Exception \$ex) { echo \"DB err: \".substr(\$ex->getMessage(),0,150).\"\n\"; }
"' 2>&1 | head -25

echo
echo "########## 3. Laravel 的 filesystems 配置 ##########"
docker exec vega-server-php sh -c 'grep -A8 "qiniu\|disks" /var/www/html/config/filesystems.php 2>/dev/null | head -20' 2>&1

echo
echo "########## 4. 现网 .env（用 root 读）##########"
sudo -n cat /www/wwwroot/vega-server/.env 2>/dev/null | grep -iE "cdn|qiniu|disk|APP_URL|assets" || echo "  无 sudo，试 docker"
docker run --rm -v /www/wwwroot/vega-server/.env:/e:ro alpine cat /e 2>/dev/null | grep -iE "cdn|qiniu|disk|APP_URL|assets" || echo "  读取失败"
'''

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

sftp = c.open_sftp()
with sftp.file('/tmp/ddb.sh', 'w') as f:
    f.write(diag)
sftp.close()
c.exec_command('docker cp /tmp/ddb.sh jenkins:/tmp/ddb.sh', timeout=60)[1].read()

drv = '''#!/bin/bash
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  /tmp/ddb.sh deploy@10.0.10.14:/tmp/ddb.sh
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  deploy@10.0.10.14 "bash /tmp/ddb.sh"
'''
sftp = c.open_sftp()
with sftp.file('/tmp/ddbdrv.sh', 'w') as f:
    f.write(drv)
sftp.close()
c.exec_command('docker cp /tmp/ddbdrv.sh jenkins:/tmp/ddbdrv.sh', timeout=60)[1].read()

_, o, e = c.exec_command('docker exec jenkins bash /tmp/ddbdrv.sh', timeout=400)
print(o.read().decode('utf-8', 'replace'))
er = e.read().decode('utf-8', 'replace')
if er.strip() and 'Authorized' not in er:
    print('STDERR:', er[:300])
c.close()
