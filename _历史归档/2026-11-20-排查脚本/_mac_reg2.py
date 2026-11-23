import sys, paramiko
sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.33.68', username='admin', password='5555', timeout=20,
          allow_agent=False, look_for_keys=False)

cmd = r'''
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
REG=moyoung-ap-southeast-1.cr.volces.com

echo "########## mac -> 火山仓库 只读测速 ##########"

echo "--- 1. TLS 连通 ---"
curl -s -m 15 -o /dev/null -w "  root=%{http_code} time=%{time_total}s\n" https://$REG/v2/ 2>&1

echo
echo "--- 2. 取 token ---"
TOKEN=$(curl -s -m 20 "https://$REG/service/token?service=harbor-registry&scope=repository:service/php-runtime:pull" \
  -u 'kerr@56313404:Moyoung0808@' 2>/dev/null | python3 -c 'import json,sys;print(json.load(sys.stdin).get("token",""))' 2>/dev/null)
echo "  token长度=${#TOKEN}"

echo
echo "--- 3. 取 manifest ---"
curl -s -m 20 -H "Authorization: Bearer $TOKEN" \
  -H 'Accept: application/vnd.oci.image.manifest.v1+json' \
  -o /tmp/man.json -w "  manifest_http=%{http_code} size=%{size_download}\n" \
  "https://$REG/v2/service/php-runtime/manifests/8.2-fpm-arm64" 2>&1

echo
echo "--- 4. 下载测速：256KB ---"
curl -s -m 30 -H "Authorization: Bearer $TOKEN" -r 0-262143 -o /dev/null \
  -w "  256KB: http=%{http_code} size=%{size_download} speed=%{speed_download}B/s time=%{time_total}s\n" \
  "https://$REG/v2/service/php-runtime/blobs/sha256:acd43e9bebc37bc4ba7a5f47bd7598913337803e53d468f37d940f11f5d5f1ef" 2>&1

echo
echo "--- 5. 下载测速：2MB ---"
curl -s -m 40 -H "Authorization: Bearer $TOKEN" -r 0-2097151 -o /dev/null \
  -w "  2MB: http=%{http_code} size=%{size_download} speed=%{speed_download}B/s time=%{time_total}s\n" \
  "https://$REG/v2/service/php-runtime/blobs/sha256:acd43e9bebc37bc4ba7a5f47bd7598913337803e53d468f37d940f11f5d5f1ef" 2>&1

echo
echo "--- 6. 下载测速：10MB（判断能否实际拉镜像）---"
curl -s -m 60 -H "Authorization: Bearer $TOKEN" -r 0-10485759 -o /dev/null \
  -w "  10MB: http=%{http_code} size=%{size_download} speed=%{speed_download}B/s time=%{time_total}s\n" \
  "https://$REG/v2/service/php-runtime/blobs/sha256:acd43e9bebc37bc4ba7a5f47bd7598913337803e53d468f37d940f11f5d5f1ef" 2>&1
'''

_, out, err = c.exec_command(cmd, timeout=400)
print(out.read().decode('utf-8', 'replace'))
e = err.read().decode('utf-8', 'replace')
if e.strip():
    print('STDERR:', e[:400])
c.close()