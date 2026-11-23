import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

script = r'''#!/bin/bash
echo "############### 正式服 10.0.10.14 磁盘 ###############"
echo
echo "=== 1. 所有分区使用情况 ==="
df -hT 2>/dev/null | grep -vE "tmpfs|overlay|shm" | head -10

echo
echo "=== 2. /data 所在分区 ==="
df -hT /data 2>/dev/null

echo
echo "=== 3. /data 下各目录占用 ==="
du -sh /data/* 2>/dev/null | sort -rh | head -10

echo
echo "=== 4. uploads 源目录大小（要迁的）==="
du -sh /www/wwwroot/vega-server/public/uploads 2>/dev/null
echo "--- 文件数 ---"
find /www/wwwroot/vega-server/public/uploads -type f 2>/dev/null | wc -l

echo
echo "=== 5. /www 所在分区（源在哪）==="
df -hT /www/wwwroot/vega-server/public/uploads 2>/dev/null

echo
echo "=== 6. docker 占用 ==="
docker system df 2>/dev/null
'''

sftp = c.open_sftp()
with sftp.file('/tmp/df.sh', 'w') as f:
    f.write(script)
sftp.close()
c.exec_command('docker cp /tmp/df.sh jenkins:/tmp/df.sh', timeout=60)[1].read()

drv = '''#!/bin/bash
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  /tmp/df.sh deploy@10.0.10.14:/tmp/df.sh
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  deploy@10.0.10.14 "bash /tmp/df.sh"
'''
sftp = c.open_sftp()
with sftp.file('/tmp/dfdrv.sh', 'w') as f:
    f.write(drv)
sftp.close()
c.exec_command('docker cp /tmp/dfdrv.sh jenkins:/tmp/dfdrv.sh', timeout=60)[1].read()

_, o, e = c.exec_command('docker exec jenkins bash /tmp/dfdrv.sh', timeout=300)
print(o.read().decode('utf-8', 'replace'))
c.close()
