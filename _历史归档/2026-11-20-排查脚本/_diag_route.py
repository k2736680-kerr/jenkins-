import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

diag = r'''#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/$(id -u)
export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock

echo "########## 1. 找待选表盘列表的正确路由 ##########"
docker exec vega-server-php sh -c 'php /var/www/html/artisan route:list 2>/dev/null | grep -iE "faces|face" | head -20' 2>&1

echo
echo "########## 2. faces 表和 faces_new 表的图片字段 ##########"
docker exec vega-server-php sh -c 'php -r "
\$e=file_get_contents(\"/var/www/html/.env\");
preg_match(\"/DB_HOST=(.*)/\",\$e,\$h); preg_match(\"/DB_DATABASE=(.*)/\",\$e,\$d);
preg_match(\"/DB_USERNAME=(.*)/\",\$e,\$u); preg_match(\"/DB_PASSWORD=(.*)/\",\$e,\$p);
\$h=trim(\$h[1]); \$d=trim(\$d[1]); \$u=trim(\$u[1]); \$p=trim(\$p[1]);
\$pdo=new PDO(\"mysql:host=\$h;dbname=\$d\",\$u,\$p);
foreach([\"faces\",\"faces_new\",\"face_tpl_faces\"] as \$t){
  echo \"=== \$t ===\n\";
  try {
    \$cols=\$pdo->query(\"SHOW COLUMNS FROM \`\$t\`\")->fetchAll(PDO::FETCH_ASSOC);
    \$names=array_map(fn(\$c)=>\$c[\"Field\"],\$cols);
    echo \"  字段: \" . implode(\", \", array_slice(\$names,0,15)) . \"\n\";
    \$rows=\$pdo->query(\"SELECT * FROM \`\$t\` LIMIT 2\")->fetchAll(PDO::FETCH_ASSOC);
    foreach(\$rows as \$r){
      foreach(\$r as \$k=>\$v){
        if (preg_match(\"/(img|image|pic|cover|thumb|url|path)/i\",\$k) && \$v) {
          echo \"    \$k = \" . substr((string)\$v,0,100) . \"\n\";
        }
      }
      echo \"    ---\n\";
    }
  } catch(Exception \$ex){ echo \"  err: \".substr(\$ex->getMessage(),0,80).\"\n\"; }
}
"' 2>&1 | head -40
'''

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

sftp = c.open_sftp()
with sftp.file('/tmp/droute.sh', 'w') as f:
    f.write(diag)
sftp.close()
c.exec_command('docker cp /tmp/droute.sh jenkins:/tmp/droute.sh', timeout=60)[1].read()

drv = '''#!/bin/bash
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  /tmp/droute.sh deploy@10.0.10.14:/tmp/droute.sh
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  deploy@10.0.10.14 "bash /tmp/droute.sh"
'''
sftp = c.open_sftp()
with sftp.file('/tmp/droutedrv.sh', 'w') as f:
    f.write(drv)
sftp.close()
c.exec_command('docker cp /tmp/droutedrv.sh jenkins:/tmp/droutedrv.sh', timeout=60)[1].read()

_, o, e = c.exec_command('docker exec jenkins bash /tmp/droutedrv.sh', timeout=400)
print(o.read().decode('utf-8', 'replace'))
er = e.read().decode('utf-8', 'replace')
if er.strip() and 'Authorized' not in er:
    print('STDERR:', er[:300])
c.close()
