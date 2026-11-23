import base64
import json
import ssl
import sys
import time
import urllib.error
import urllib.request

sys.stdout.reconfigure(encoding='utf-8')

REG = 'moyoung-ap-southeast-1.cr.volces.com'
REPO = 'service/php-runtime'
TAG = '8.2-fpm-arm64'
USER = 'kerr@56313404'
PASS = 'Moyoung0808@'

ctx = ssl.create_default_context()
ctx.check_hostname = False
ctx.verify_mode = ssl.CERT_NONE


def get(url, headers=None, auth=None, timeout=30):
    r = urllib.request.Request(url, headers=headers or {})
    if auth:
        tok = base64.b64encode(f'{auth[0]}:{auth[1]}'.encode()).decode()
        r.add_header('Authorization', f'Basic {tok}')
    try:
        with urllib.request.urlopen(r, timeout=timeout, context=ctx) as resp:
            return resp.status, resp.read(), dict(resp.headers)
    except urllib.error.HTTPError as e:
        return e.code, e.read(), dict(e.headers)
    except Exception as e:
        return None, str(e).encode(), {}


print('=' * 60)
print('本机 -> 火山仓库 连通性测试')
print('=' * 60)

t0 = time.time()
st, body, _ = get(f'https://{REG}/v2/', timeout=15)
print(f'1. TLS 连通: status={st} time={time.time()-t0:.2f}s  (401=正常，需要认证)')

t0 = time.time()
st, body, _ = get(
    f'https://{REG}/service/token?service=harbor-registry&scope=repository:{REPO}:pull',
    auth=(USER, PASS), timeout=20)
print(f'2. 取 token: status={st} time={time.time()-t0:.2f}s')
if st != 200:
    print(f'   失败: {body[:300]}')
    sys.exit(1)
token = json.loads(body)['token']
print(f'   token 长度: {len(token)}')

H = {'Authorization': f'Bearer {token}',
     'Accept': 'application/vnd.oci.image.manifest.v1+json,application/vnd.docker.distribution.manifest.v2+json'}

t0 = time.time()
st, body, h = get(f'https://{REG}/v2/{REPO}/manifests/{TAG}', headers=H, timeout=25)
print(f'3. 取 manifest: status={st} time={time.time()-t0:.2f}s')
if st != 200:
    print(f'   失败: {body[:300]}')
    sys.exit(1)

man = json.loads(body)
print(f'   config: {man["config"]["digest"][:28]}... ({man["config"]["size"]} B)')
print(f'   layers: {len(man["layers"])} 个')
total = sum(l['size'] for l in man['layers'])
print(f'   总计: {total/1024/1024:.1f} MB')

print()
print('4. 下载测速（最大层的前 5MB）')
biggest = max(man['layers'], key=lambda x: x['size'])
print(f'   目标层: {biggest["digest"][:28]}... ({biggest["size"]/1024/1024:.1f} MB)')
url = f'https://{REG}/v2/{REPO}/blobs/{biggest["digest"]}'

r = urllib.request.Request(url, headers={**H, 'Range': 'bytes=0-5242879'})
t0 = time.time()
try:
    with urllib.request.urlopen(r, timeout=90, context=ctx) as resp:
        data = resp.read()
    dt = time.time() - t0
    speed = len(data) / dt / 1024
    print(f'   下载 {len(data)/1024/1024:.2f} MB，耗时 {dt:.2f}s')
    print(f'   速度: {speed:.0f} KB/s')
    print(f'   按此速度下载完 468.8MB 约需 {468.8*1024/speed/60:.1f} 分钟')
except Exception as ex:
    print(f'   失败: {type(ex).__name__}: {ex}')
