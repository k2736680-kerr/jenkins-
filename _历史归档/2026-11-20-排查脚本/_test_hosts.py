import sys, paramiko
sys.stdout.reconfigure(encoding='utf-8')

HOSTS = [
    ('155',  '10.0.30.155', 'kerr',   'hdfs@100.com', 'linux'),
    ('214',  '10.0.80.214', 'kerr',   'hdfs@100.com', 'linux'),
    ('prod', '10.0.10.14',  'deploy', 'Moyoung0808@', 'linux'),
]

REG = 'moyoung-ap-southeast-1.cr.volces.com'
BLOB = 'sha256:acd43e9bebc37bc4ba7a5f47bd7598913337803e53d468f37d940f11f5d5f1ef'

SCRIPT = r'''
REG=%s
BLOB=%s
echo "  arch=$(uname -m)"
TOKEN=$(curl -s -m 15 "https://$REG/service/token?service=harbor-registry&scope=repository:service/php-runtime:pull" \
  -u 'kerr@56313404:Moyoung0808@' 2>/dev/null | sed -n 's/.*"token":"\([^"]*\)".*/\1/p')
if [ -z "$TOKEN" ]; then echo "  TOKEN_FAIL"; exit 0; fi
echo "  token=OK"
curl -s -m 30 -H "Authorization: Bearer $TOKEN" -r 0-2097151 -o /dev/null \
  -w "  2MB: http=%%{http_code} speed=%%{speed_download}B/s time=%%{time_total}s\n" \
  "https://$REG/v2/service/php-runtime/blobs/$BLOB" 2>&1
''' % (REG, BLOB)

for name, host, user, pw, os_ in HOSTS:
    print('=' * 60)
    print(f'{name}  {host}')
    print('=' * 60)
    try:
        c = paramiko.SSHClient()
        c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
        c.connect(host, username=user, password=pw, timeout=12,
                  allow_agent=False, look_for_keys=False, banner_timeout=12)
        _, out, err = c.exec_command(SCRIPT, timeout=90)
        print(out.read().decode('utf-8', 'replace'))
        e = err.read().decode('utf-8', 'replace')
        if e.strip():
            print('  STDERR:', e[:200])
        c.close()
    except Exception as ex:
        print(f'  连接失败: {type(ex).__name__}')