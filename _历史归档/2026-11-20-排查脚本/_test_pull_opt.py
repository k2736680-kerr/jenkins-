import sys, paramiko
sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

cmd = r'''
REG=moyoung-ap-southeast-1.cr.volces.com
BLOB=sha256:acd43e9bebc37bc4ba7a5f47bd7598913337803e53d468f37d940f11f5d5f1ef

echo "########## 155 自己到火山 blob 的连通性再确认 ##########"
TOKEN=$(curl -s "https://$REG/service/token?service=harbor-registry&scope=repository:service/php-runtime:pull" \
  -u 'kerr@56313404:Moyoung0808@' 2>/dev/null | sed -n 's/.*"token":"\([^"]*\)".*/\1/p')

echo "--- 10MB 测试 ---"
timeout 30 curl -s -H "Authorization: Bearer $TOKEN" -r 0-10485760 -o /dev/null \
  -w "  http=%{http_code} speed=%{speed_download}B/s time=%{time_total}s\n" \
  "https://$REG/v2/service/php-runtime/blobs/$BLOB" 2>&1 || echo "  超时(30s)"

echo
echo "########## 其他构建机能拉吗 ##########"
for h in 10.0.30.50 10.0.30.52 10.0.30.53 10.0.30.55; do
  r=$(timeout 8 ssh -o BatchMode=yes -o StrictHostKeyChecking=no -o ConnectTimeout=5 \
      hadoop@$h 'echo OK; docker version --format "{{.Server.Version}}" 2>&1 | head -1' 2>&1 | tr '\n' ' ')
  echo "  $h -> $r"
done

echo
echo "########## 155 上有没有 curl/wget 能走代理下的测速 ##########"
echo "--- 用 17887 代理再测 ---"
timeout 30 curl -s -x http://10.0.30.155:17887 -H "Authorization: Bearer $TOKEN" -r 0-10485760 -o /dev/null \
  -w "  proxy17887: http=%{http_code} speed=%{speed_download}B/s time=%{time_total}s\n" \
  "https://$REG/v2/service/php-runtime/blobs/$BLOB" 2>&1 || echo "  代理也超时"
'''

_, out, err = c.exec_command(cmd, timeout=350)
print(out.read().decode('utf-8', 'replace'))
c.close()