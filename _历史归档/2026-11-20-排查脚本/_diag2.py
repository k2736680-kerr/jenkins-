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
FIRST=sha256:acd43e9bebc37bc4ba7a5f47bd7598913337803e53d468f37d940f11f5d5f1ef

echo "=== 1. 直连下载 5MB（当前 dockerd 的行为）==="
timeout 40 curl -s -H "Authorization: Bearer $TOKEN" -r 0-5242880 \
  -o /dev/null -w "  直连: http=%{http_code} speed=%{speed_download}B/s time=%{time_total}s\n" \
  "https://$REG/v2/service/php-runtime/blobs/$FIRST" 2>&1 || echo "  直连: 超时"

echo
echo "=== 2. 走 155 自己的代理 17887 ==="
timeout 40 curl -s -x http://10.0.30.155:17887 -H "Authorization: Bearer $TOKEN" -r 0-5242880 \
  -o /dev/null -w "  代理: http=%{http_code} speed=%{speed_download}B/s time=%{time_total}s\n" \
  "https://$REG/v2/service/php-runtime/blobs/$FIRST" 2>&1 || echo "  代理: 超时"

echo
echo "=== 3. 走 17888（备用端口）==="
timeout 40 curl -s -x http://10.0.30.155:17888 -H "Authorization: Bearer $TOKEN" -r 0-5242880 \
  -o /dev/null -w "  17888: http=%{http_code} speed=%{speed_download}B/s time=%{time_total}s\n" \
  "https://$REG/v2/service/php-runtime/blobs/$FIRST" 2>&1 || echo "  17888: 超时"

echo
echo "=== 4. DNS 解析仓库到哪个 IP ==="
getent hosts $REG 2>/dev/null || nslookup $REG 2>/dev/null | tail -5

echo
echo "=== 5. 已是 arm64 基础镜像的 layer 有没有落盘 ==="
docker system df | head -3
'''

_, out, err = c.exec_command(cmd, timeout=280)
print(out.read().decode('utf-8', 'replace'))
c.close()