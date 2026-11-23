import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

test = '''#!/bin/bash
REG=moyoung-cn-guangzhou.cr.volces.com
USER='kerr@56313404'
PASS='Moyoung0808@'
BLOB=sha256:acd43e9bebc37bc4ba7a5f47bd7598913337803e53d468f37d940f11f5d5f1ef

echo "=== 连通性 ==="
curl -s -m 10 -o /dev/null -w "  v2/: http=%{http_code} time=%{time_total}s\\n" https://$REG/v2/ 2>&1

echo
echo "=== 取 token ==="
TOKEN=$(curl -s -m 15 "https://$REG/service/token?service=harbor-registry&scope=repository:service/php-runtime:pull" \\
  -u "$USER:$PASS" 2>/dev/null | sed -n 's/.*"token":"\\([^"]*\\)".*/\\1/p')
echo "  token=${#TOKEN}"

echo
echo "=== 下载测速 ==="
if [ -n "$TOKEN" ]; then
  curl -s -m 25 -H "Authorization: Bearer $TOKEN" -r 0-5242879 -o /dev/null \\
    -w "  5MB: http=%{http_code} size=%{size_download} speed=%{speed_download}B/s time=%{time_total}s\\n" \\
    "https://$REG/v2/service/php-runtime/blobs/$BLOB" 2>&1
  echo
  echo "=== 10MB 测速 ==="
  curl -s -m 40 -H "Authorization: Bearer $TOKEN" -r 0-10485759 -o /dev/null \\
    -w "  10MB: http=%{http_code} size=%{size_download} speed=%{speed_download}B/s time=%{time_total}s\\n" \\
    "https://$REG/v2/service/php-runtime/blobs/$BLOB" 2>&1
fi
'''

# 155
print('=' * 68)
print('155 (10.0.30.155) 从广州仓库拉取')
print('=' * 68)
try:
    c = paramiko.SSHClient()
    c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
    c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
              allow_agent=False, look_for_keys=False)
    _, o, e = c.exec_command(test, timeout=180)
    print(o.read().decode('utf-8', 'replace'))
    c.close()
except Exception as ex:
    print(f'失败: {ex}')

# 正式服通过跳板
print()
print('=' * 68)
print('正式服 (10.0.10.14) 从广州仓库拉取')
print('=' * 68)
try:
    c = paramiko.SSHClient()
    c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
    c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
              allow_agent=False, look_for_keys=False)
    sftp = c.open_sftp()
    with sftp.file('/tmp/gztest.sh', 'w') as f:
        f.write(test)
    sftp.close()
    c.exec_command('docker cp /tmp/gztest.sh jenkins:/tmp/gztest.sh', timeout=60)[1].read()

    drv = '''#!/bin/bash
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  /tmp/gztest.sh deploy@10.0.10.14:/tmp/gztest.sh
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  deploy@10.0.10.14 "bash /tmp/gztest.sh"
'''
    sftp = c.open_sftp()
    with sftp.file('/tmp/gzdrv.sh', 'w') as f:
        f.write(drv)
    sftp.close()
    c.exec_command('docker cp /tmp/gzdrv.sh jenkins:/tmp/gzdrv.sh', timeout=60)[1].read()

    _, o, e = c.exec_command('docker exec jenkins bash /tmp/gzdrv.sh', timeout=200)
    print(o.read().decode('utf-8', 'replace'))
    c.close()
except Exception as ex:
    print(f'失败: {ex}')
