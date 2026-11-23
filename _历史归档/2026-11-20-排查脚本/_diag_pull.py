import sys, paramiko
sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

cmd = r'''
echo "=== dockerd 的代理配置 ==="
cat /etc/systemd/system/docker.service.d/*.conf 2>/dev/null | head -20
echo "--- 或 ---"
cat /etc/docker/daemon.json 2>/dev/null | head -20
echo "--- 环境变量 ---"
systemctl show docker --property=Environment 2>/dev/null | head -3

echo
echo "=== 关键：手动测拉取 manifest 是否正常 ==="
IMG=moyoung-ap-southeast-1.cr.volces.com/service/php-runtime
TOKEN=$(curl -s "https://moyoung-ap-southeast-1.cr.volces.com/service/token?service=harbor-registry&scope=repository:service/php-runtime:pull" \
  -u 'kerr@56313404:Moyoung0808@' 2>/dev/null | sed -n 's/.*"token":"\([^"]*\)".*/\1/p')
echo "token 长度: ${#TOKEN}"
if [ -n "$TOKEN" ]; then
  echo "--- 取 manifest ---"
  curl -s -H "Authorization: Bearer $TOKEN" \
    -H 'Accept: application/vnd.oci.image.manifest.v1+json' \
    "https://moyoung-ap-southeast-1.cr.volces.com/v2/service/php-runtime/manifests/8.2-fpm-arm64" \
    -o /tmp/man.json -w "manifest_http=%{http_code} size=%{size_download}\n"
  echo "--- 各个 blob 大小 ---"
  python3 -c "
import json
m=json.load(open('/tmp/man.json'))
print('config:', m['config']['digest'][:20], m['config']['size'], 'bytes')
print('layers:', len(m['layers']))
total=0
for l in m['layers']:
    total += l['size']
    print('  ', l['digest'][:20], f\"{l['size']/1024/1024:.1f} MB\")
print(f'总计: {total/1024/1024:.1f} MB')
" 2>&1
fi

echo
echo "=== 测一下 blob 下载速度（取第一个 layer 的前 5MB）==="
if [ -n "$TOKEN" ]; then
  FIRST=$(python3 -c "import json;print(json.load(open('/tmp/man.json'))['layers'][0]['digest'])" 2>/dev/null)
  echo "layer: $FIRST"
  timeout 25 curl -s -H "Authorization: Bearer $TOKEN" \
    -r 0-5242880 \
    -o /dev/null -w "blob_http=%{http_code} speed=%{speed_download} B/s time=%{time_total}s\n" \
    "https://moyoung-ap-southeast-1.cr.volces.com/v2/service/php-runtime/blobs/$FIRST" 2>&1
fi
'''

_, out, err = c.exec_command(cmd, timeout=200)
print(out.read().decode('utf-8', 'replace'))
e = err.read().decode('utf-8', 'replace')
if e.strip():
    print('STDERR:', e[:400])
c.close()