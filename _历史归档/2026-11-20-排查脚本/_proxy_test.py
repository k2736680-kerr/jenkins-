import sys, paramiko
sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

REG = 'moyoung-ap-southeast-1.cr.volces.com'
BLOB = 'sha256:acd43e9bebc37bc4ba7a5f47bd7598913337803e53d468f37d940f11f5d5f1ef'

cmd = f'''
REG={REG}
BLOB={BLOB}

TOKEN=$(curl -s -m 15 "https://$REG/service/token?service=harbor-registry&scope=repository:service/php-runtime:pull" \\
  -u 'kerr@56313404:Moyoung0808@' 2>/dev/null | sed -n 's/.*"token":"\\([^"]*\\)".*/\\1/p')

echo "########## 1. 测各种代理端口 ##########"
for p in 17887 17888 7890 7897; do
  r=$(curl -s -m 12 -x http://10.0.30.155:$p -H "Authorization: Bearer $TOKEN" -r 0-1048575 -o /dev/null \\
      -w "%{{http_code}}|%{{speed_download}}" "https://$REG/v2/service/php-runtime/blobs/$BLOB" 2>&1)
  echo "  端口 $p -> $r"
done

echo
echo "########## 2. 直连多次采样（看是否抖动） ##########"
for i in 1 2 3; do
  curl -s -m 20 -H "Authorization: Bearer $TOKEN" -r 0-524287 -o /dev/null \\
    -w "  第$i次 512KB: %{{http_code}} speed=%{{speed_download}}B/s time=%{{time_total}}s\\n" \\
    "https://$REG/v2/service/php-runtime/blobs/$BLOB" 2>&1
done

echo
echo "########## 3. 正式服通过跳板测 ##########"
docker exec jenkins sh -c '
timeout 30 ssh -i /tmp/prodkey -o BatchMode=yes -o StrictHostKeyChecking=no \\
  -o IdentitiesOnly=yes -o ConnectTimeout=8 deploy@10.0.10.14 "
TOKEN=\\$(curl -s -m 15 \\"https://'$REG'/service/token?service=harbor-registry&scope=repository:service/php-runtime:pull\\" -u \\"kerr@56313404:Moyoung0808@\\" 2>/dev/null | sed -n \\"s/.*\\\\\\"token\\\\\\":\\\\\\"\\([^\\\\\\"]*\\\\)\\\\\\".*/\\\\1/p\\")
echo \\"  token长度=\\${{#TOKEN}}\\"
curl -s -m 20 -H \\"Authorization: Bearer \\$TOKEN\\" -r 0-1048575 -o /dev/null -w \\"  正式服 1MB: http=%{{http_code}} speed=%{{speed_download}}B/s\\\\n\\" \\"https://'$REG'/v2/service/php-runtime/blobs/'$BLOB'\\" 2>&1
" 2>&1 | tail -5'
'''

_, out, err = c.exec_command(cmd, timeout=400)
print(out.read().decode('utf-8', 'replace'))
e = err.read().decode('utf-8', 'replace')
if e.strip():
    print('STDERR:', e[:500])
c.close()