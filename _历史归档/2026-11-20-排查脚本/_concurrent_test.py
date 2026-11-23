import base64
import json
import ssl
import sys
import threading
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


st, body, _ = get(
    f'https://{REG}/service/token?service=harbor-registry&scope=repository:{REPO}:pull',
    auth=(USER, PASS), timeout=20)
token = json.loads(body)['token']
H = {'Authorization': f'Bearer {token}',
     'Accept': 'application/vnd.oci.image.manifest.v1+json'}
st, body, _ = get(f'https://{REG}/v2/{REPO}/manifests/{TAG}', headers=H, timeout=25)
man = json.loads(body)
biggest = max(man['layers'], key=lambda x: x['size'])
url = f'https://{REG}/v2/{REPO}/blobs/{biggest["digest"]}'

# 测 1 连接 vs 4 并发，各 2MB
CHUNK = 2 * 1024 * 1024


def fetch(start):
    r = urllib.request.Request(
        url, headers={**H, 'Range': f'bytes={start}-{start + CHUNK - 1}'})
    t0 = time.time()
    try:
        with urllib.request.urlopen(r, timeout=120, context=ctx) as resp:
            n = len(resp.read())
        return n, time.time() - t0
    except Exception as e:
        return 0, time.time() - t0


print('=' * 60)
print('并发能力测试')
print('=' * 60)

print('\n【单连接 2MB】')
n, dt = fetch(0)
print(f'  {n/1024/1024:.2f} MB / {dt:.1f}s = {n/dt/1024:.0f} KB/s')

print('\n【4 并发，各 2MB】')
results = [None] * 4
threads = []
t_all = time.time()
for i in range(4):
    def run(idx=i):
        results[idx] = fetch(idx * CHUNK)
    th = threading.Thread(target=run)
    th.start()
    threads.append(th)
for th in threads:
    th.join()
elapsed = time.time() - t_all
total_bytes = sum(r[0] for r in results if r)
print(f'  总计 {total_bytes/1024/1024:.2f} MB / {elapsed:.1f}s = {total_bytes/elapsed/1024:.0f} KB/s')
for i, r in enumerate(results):
    if r:
        print(f'    线程{i+1}: {r[0]/1024/1024:.2f}MB / {r[1]:.1f}s = {r[0]/r[1]/1024:.0f} KB/s')
