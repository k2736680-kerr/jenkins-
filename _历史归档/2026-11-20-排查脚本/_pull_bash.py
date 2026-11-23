import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

driver = '''#!/bin/bash
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  deploy@10.0.10.14 'nohup bash /tmp/pull-base.sh > /dev/null 2>&1 & sleep 8; echo --- ; tail -6 /tmp/pull.log 2>/dev/null; echo ---; pgrep -c -f "docker pull"'
'''

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

sftp = c.open_sftp()
with sftp.file('/tmp/d2.sh', 'w') as f:
    f.write(driver)
sftp.close()
c.exec_command('docker cp /tmp/d2.sh jenkins:/tmp/d2.sh', timeout=60)[1].read()

_, o, e = c.exec_command('docker exec jenkins bash /tmp/d2.sh', timeout=180)
print(o.read().decode('utf-8', 'replace'))
er = e.read().decode('utf-8', 'replace')
if er.strip() and 'Authorized' not in er:
    print('STDERR:', er[:400])
c.close()