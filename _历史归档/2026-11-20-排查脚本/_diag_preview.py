import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

diag = r'''#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/$(id -u)
export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock

echo "########## 1. 查 faces 表的 preview 值 ##########"
docker exec vega-server-php sh -c 'php -r "
\$e=file_get_contents(\"/var/www/html/.env\");
preg_match(\"/DB_HOST=(.*)/\",\$e,\$h); preg_match(\"/DB_DATABASE=(.*)/\",\$e,\$d);
preg_match(\"/DB_USERNAME=(.*)/\",\$e,\$u); preg_match(\"/DB_PASSWORD=(.*)/\",\$e,\$p);
\$h=trim(\$h[1]); \$d=trim(\$d[1]); \$u=trim(\$u[1]); \$p=trim(\$p[1]);
\$pdo=new PDO(\"mysql:host=\$h;dbname=\$d\",\$u,\$p);
foreach([\"faces\",\"faces_new\"] as \$t){
  echo \"=== \$t 有 preview 的记录 ===\n\";
  \$rows=\$pdo->query(\"SELECT id,name,preview,preview_hd FROM \`\$t\` WHERE preview IS NOT NULL AND preview <> \"\" LIMIT 5\")->fetchAll(PDO::FETCH_ASSOC);
  if(!\$rows) echo \"  （无数据）\n\";
  foreach(\$rows as \$r){
    echo \"  id={\$r[\"id\"]}\n\";
    echo \"    name       = {\$r[\"name\"]}\n\";
    echo \"    preview    = {\$r[\"preview\"]}\n\";
    echo \"    preview_hd = {\$r[\"preview_hd\"]}\n\";
  }
}
"' 2>&1 | head -30

echo
echo "########## 2. 从源码看 preview 怎么拼 URL ##########"
docker exec vega-server-php sh -c 'grep -rn "preview" /var/www/html/app/Admin/Controllers/*.php 2>/dev/null | grep -iE "url|cdn|http|append|concat" | head -10' 2>&1

echo
echo "########## 3. 找 ALI_CDN 在代码里怎么用 ##########"
docker exec vega-server-php sh -c 'grep -rn "ALI_CDN\|ali_cdn\|qn-hscdn" /var/www/html/app /var/www/html/config 2>/dev/null | head -10' 2>&1

echo
echo "########## 4. helper 函数里的图片 URL 拼接 ##########"
docker exec vega-server-php sh -c 'ls /var/www/html/app/Helpers/ 2>/dev/null; grep -rn "function.*[Ii]mage\|function.*[Pp]review" /var/www/html/app/Helpers/*.php 2>/dev/null | head -8' 2>&1
'''

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

sftp = c.open_sftp()
with sftp.file('/tmp/dprev.sh', 'w') as f:
    f.write(diag)
sftp.close()
c.exec_command('docker cp /tmp/dprev.sh jenkins:/tmp/dprev.sh', timeout=60)[1].read()

drv = '''#!/bin/bash
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  /tmp/dprev.sh deploy@10.0.10.14:/tmp/dprev.sh
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  deploy@10.0.10.14 "bash /tmp/dprev.sh"
'''
sftp = c.open_sftp()
with sftp.file('/tmp/dprevdrv.sh', 'w') as f:
    f.write(drv)
sftp.close()
c.exec_command('docker cp /tmp/dprevdrv.sh jenkins:/tmp/dprevdrv.sh', timeout=60)[1].read()

_, o, e = c.exec_command('docker exec jenkins bash /tmp/dprevdrv.sh', timeout=400)
print(o.read().decode('utf-8', 'replace'))
er = e.read().decode('utf-8', 'replace')
if er.strip() and 'Authorized' not in er:
    print('STDERR:', er[:300])
c.close()
