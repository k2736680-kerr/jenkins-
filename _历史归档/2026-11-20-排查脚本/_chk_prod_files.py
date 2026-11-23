import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

script = r'''#!/bin/bash
echo "########## 正式服上的包 ##########"
ls -la /tmp/_bundle.tar.gz /tmp/vega-src.tar.gz 2>/dev/null

echo
echo "########## 正式服上包的内容 ##########"
rm -rf /tmp/_chk2 && mkdir -p /tmp/_chk2
tar xzf /tmp/_bundle.tar.gz -C /tmp/_chk2/
echo "--- ignore 参数计数 ---"
grep -c "ignore-platform-req=php" /tmp/_chk2/Dockerfile

echo
echo "########## 解包工作目录现状 ##########"
ls -la /tmp/vega-real/docker/8.2-fpm/ 2>/dev/null
echo "--- 工作目录里 Dockerfile 的 ignore 计数 ---"
grep -c "ignore-platform-req=php" /tmp/vega-real/docker/8.2-fpm/Dockerfile 2>/dev/null

echo
echo "########## vega-src 里的 Dockerfile（冲突源）##########"
rm -rf /tmp/_chk3 && mkdir -p /tmp/_chk3
tar xzf /tmp/vega-src.tar.gz -C /tmp/_chk3/ ./docker/8.2-fpm/Dockerfile 2>/dev/null
echo "--- vega-src 里那份的 ignore 计数 ---"
grep -c "ignore-platform-req=php" /tmp/_chk3/docker/8.2-fpm/Dockerfile 2>/dev/null || echo "读取失败"
'''

sftp = c.open_sftp()
with sftp.file('/tmp/chk-prod.sh', 'w') as f:
    f.write(script)
sftp.close()
c.exec_command('docker cp /tmp/chk-prod.sh jenkins:/tmp/chk-prod.sh', timeout=60)[1].read()

drv = '''#!/bin/bash
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  /tmp/chk-prod.sh deploy@10.0.10.14:/tmp/chk-prod.sh
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  deploy@10.0.10.14 "bash /tmp/chk-prod.sh"
'''
sftp = c.open_sftp()
with sftp.file('/tmp/chk-prod-drv.sh', 'w') as f:
    f.write(drv)
sftp.close()
c.exec_command('docker cp /tmp/chk-prod-drv.sh jenkins:/tmp/chk-prod-drv.sh', timeout=60)[1].read()

_, o, e = c.exec_command('docker exec jenkins bash /tmp/chk-prod-drv.sh', timeout=200)
print(o.read().decode('utf-8', 'replace'))
er = e.read().decode('utf-8', 'replace')
if er.strip() and 'Authorized' not in er:
    print('STDERR:', er[:300])
c.close()
