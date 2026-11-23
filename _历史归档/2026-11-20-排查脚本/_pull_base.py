import sys, paramiko
sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

cmd = r'''
set -o pipefail
REG=moyoung-ap-southeast-1.cr.volces.com
IMG=$REG/service/php-runtime:8.2-fpm-arm64

echo "=== 登录 ==="
docker login $REG -u 'kerr@56313404' -p 'Moyoung0808@' 2>&1 | tail -1

echo
echo "=== 拉取 $IMG ==="
date '+%H:%M:%S start'
if docker pull --platform linux/arm64 "$IMG" 2>&1 | tail -8; then
  date '+%H:%M:%S done'
else
  echo "PULL_FAILED"
  date '+%H:%M:%S failed'
fi

echo
echo "=== 确认 ==="
docker images "$IMG" --format '{{.Repository}}:{{.Tag}} | {{.Size}} | {{.ID}}'
docker inspect "$IMG" --format 'Arch={{.Architecture}} OS={{.Os}}'
'''

_, out, err = c.exec_command(cmd, timeout=1800)
print(out.read().decode('utf-8', 'replace'))
e = err.read().decode('utf-8', 'replace')
if e.strip():
    print('STDERR:', e[:500])
c.close()