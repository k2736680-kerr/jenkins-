import sys, paramiko
sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

cmd = r'''
REG=moyoung-ap-southeast-1.cr.volces.com
TOKEN=$(curl -s "https://$REG/service/token?service=harbor-registry&scope=repository:service/php-runtime:pull" \
  -u 'kerr@56313404:Moyoung0808@' 2>/dev/null | sed -n 's/.*"token":"\([^"]*\)".*/\1/p')
BLOB=sha256:acd43e9bebc37bc4ba7a5f47bd7598913337803e53d468f37d940f11f5d5f1ef
URL="https://$REG/v2/service/php-runtime/blobs/$BLOB"

echo "=== 逐步放大 range，找断点 ==="
for sz in 65536 262144 1048576 4194304; do
  r=$(timeout 25 curl -s -H "Authorization: Bearer $TOKEN" -r 0-$((sz-1)) -o /tmp/t.bin \
      -w "%{http_code}|%{size_download}|%{time_total}" "$URL" 2>&1)
  actual=$(stat -c %s /tmp/t.bin 2>/dev/null || echo 0)
  echo "  range=${sz}B -> http/size/time=$r  实际落盘=${actual}B"
done

echo
echo "=== 试 HTTP/1.0 + 关闭 keepalive ==="
timeout 25 curl -s --http1.0 -H "Authorization: Bearer $TOKEN" -r 0-1048575 -o /dev/null \
  -w "  http1.0: %{http_code} size=%{size_download} time=%{time_total}\n" "$URL" 2>&1 || echo "  超时"

echo
echo "=== 试关闭 TLS 会话复用 ==="
timeout 25 curl -s --no-sessionid -H "Authorization: Bearer $TOKEN" -r 0-1048575 -o /dev/null \
  -w "  nosess: %{http_code} size=%{size_download}\n" "$URL" 2>&1 || echo "  超时"

echo
echo "=== 直接 HEAD manifest 确认小请求正常 ==="
timeout 15 curl -sI -H "Authorization: Bearer $TOKEN" \
  -H 'Accept: application/vnd.oci.image.manifest.v1+json' \
  "$REG/v2/service/php-runtime/manifests/8.2-fpm-arm64" 2>&1 | head -6 || \
  timeout 15 curl -sI -H "Authorization: Bearer $TOKEN" -H 'Accept: application/vnd.oci.image.manifest.v1+json' \
  "https://$REG/v2/service/php-runtime/manifests/8.2-fpm-arm64" 2>&1 | head -6
'''

_, out, err = c.exec_command(cmd, timeout=300)
print(out.read().decode('utf-8', 'replace'))
c.close()